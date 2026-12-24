package io.github.nanomuse.wechat

import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * [WeChat v2] Inbound media helpers ported from the published ClawBot/iLink
 * behaviour (same getuploadurl/CDN scheme as Operit2's plugin): a WeChat CDN
 * URL + an AES-128-ECB / PKCS#7 key. Only inbound images are surfaced to the
 * chat right now; everything else gets an honest notice.
 *
 * Pure JVM (no Android imports) except nothing here touches the UI.
 */
object WeChatMedia {
    const val CDN_BASE = "https://novac2c.cdn.weixin.qq.com/c2c"
    const val MAX_MEDIA_BYTES = 25L * 1024 * 1024

    /** CDN URL: explicit full_url, else the documented download endpoint. */
    fun downloadUrl(fullUrl: String, encryptQueryParam: String): String? {
        val f = fullUrl.trim()
        if (f.startsWith("https://", ignoreCase = true)) return f
        val p = encryptQueryParam.trim()
        if (p.isEmpty()) return null
        return "$CDN_BASE/download?encrypted_query_param=" + URLEncoder.encode(p, "UTF-8")
    }

    private val HEX32 = Regex("^[0-9a-fA-F]{32}$")

    /**
     * Resolves the 32-char hex AES key. image_item.aeskey is accepted as hex;
     * media.aes_key is base64 text that decodes to either 16 raw key bytes or
     * 32 hex characters (both shapes are seen in the wild).
     */
    fun resolveKeyHex(imageAesKey: String?, mediaAesKeyBase64: String?): String? {
        val direct = imageAesKey?.trim().orEmpty()
        if (HEX32.matches(direct)) return direct.lowercase()
        val enc = mediaAesKeyBase64?.trim().orEmpty()
        if (enc.isEmpty()) return null
        val decoded = runCatching { java.util.Base64.getDecoder().decode(enc) }.getOrNull() ?: return null
        if (decoded.size == 16) return decoded.joinToString("") { "%02x".format(it) }
        val asText = String(decoded, Charsets.US_ASCII)
        return if (HEX32.matches(asText)) asText.lowercase() else null
    }

    /** AES-128-ECB / PKCS#7 decrypt; throws on bad key or padding. */
    fun decryptEcb(encrypted: ByteArray, keyHex: String): ByteArray {
        require(HEX32.matches(keyHex)) { "bad key" }
        val key = ByteArray(16) { i -> keyHex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(encrypted)
    }

    /** Sniff the common image formats by magic bytes; fall back to octet-stream. */
    fun sniffImageMime(bytes: ByteArray): String {
        fun at(i: Int): Int = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        if (at(0) == 0xFF && at(1) == 0xD8) return "image/jpeg"
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return "image/png"
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46) return "image/gif"
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50) return "image/webp"
        return "application/octet-stream"
    }

    /** MIME guess from a file name extension (for inbound file items). */
    fun mimeForFileName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "pdf" -> "application/pdf"
            "txt", "md", "log", "csv" -> "text/plain"
            "json" -> "application/json"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "amr" -> "audio/amr"
            else -> "application/octet-stream"
        }
    }

    fun extensionFor(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "video/mp4" -> "mp4"
        "audio/mpeg" -> "mp3"
        "audio/amr" -> "amr"
        "audio/ogg" -> "ogg"
        else -> "bin"
    }
}
