package io.github.nanomuse.wechat

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * [WeChat/iLink] Minimal HTTP/JSON client for the WeChat ClawBot (iLink Bot) API.
 *
 * Protocol notes live in the session archive: `ilink-bot-protocol-spec.md`.
 * Only the text path is implemented here: scan-bind (get_bot_qrcode /
 * get_qrcode_status), long-poll receive (getupdates), text send (sendmessage),
 * typing and the start/stop notifications. Media upload is out of scope.
 */
class IlinkClient(
    private val baseUrl: String = DEFAULT_BASE,
    private val botToken: String? = null,
) {
    data class QrInfo(val qrcode: String, val content: String)

    data class QrStatus(
        val status: String,
        val botToken: String = "",
        val baseUrl: String = "",
        val botId: String = "",
        val userId: String = "",
        val redirectHost: String = "",
    )

    /** [WeChat v2] One media item on an inbound message (image/voice/file/video). */
    data class InboundMedia(
        val kind: String,             // image | voice | file | video
        val fullUrl: String = "",
        val encryptQueryParam: String = "",
        val mediaAesKey: String = "", // media.aes_key (base64 text)
        val imageAesKey: String = "", // image_item.aeskey (hex text, when present)
        val fileName: String = "",
        val voiceFormat: Int = 0,
    )

    data class InboundMsg(
        val messageId: String,
        val fromUserId: String,
        val toUserId: String,
        val contextToken: String,
        val text: String,
        val kind: String,
        val messageType: Int,
        val messageState: Int,
        val groupId: String,
        val createTimeMs: Long,
        /** [WeChat v2] Text of a quoted message (inline item or ref_msg.title), if any. */
        val quoteText: String = "",
        /** [WeChat v3] Message id referenced by the quote, for local history lookup. */
        val quoteSvrId: String = "",
        /** [WeChat v2] First media item on the message, if any. */
        val media: InboundMedia? = null,
    )

    data class UpdatesResult(
        val ok: Boolean,
        val ret: Int,
        val errcode: Int,
        val errmsg: String,
        val cursor: String,
        val timeoutMs: Long,
        val msgs: List<InboundMsg>,
    )

    data class SendResult(val ok: Boolean, val ret: Int, val messageId: String)

    private val json = "application/json; charset=utf-8".toMediaType()

    private fun post(path: String, body: JSONObject, auth: Boolean, timeoutSec: Long): String {
        val url = baseUrl.trimEnd('/') + path
        val b = Request.Builder().url(url).post(body.toString().toRequestBody(json))
        commonHeaders(b)
        if (auth) {
            b.header("AuthorizationType", "ilink_bot_token")
            botToken?.let { b.header("Authorization", "Bearer $it") }
        }
        val req = b.build()
        val client = if (timeoutSec > 20) longPollClient(timeoutSec) else shortClient(timeoutSec)
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ${path}")
            return text
        }
    }

    private fun get(path: String, timeoutSec: Long): String {
        val url = baseUrl.trimEnd('/') + path
        val b = Request.Builder().url(url).get()
        commonHeaders(b)
        val req = b.build()
        val client = if (timeoutSec > 20) longPollClient(timeoutSec) else shortClient(timeoutSec)
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ${path.take(60)}")
            return text
        }
    }

    private fun commonHeaders(b: Request.Builder) {
        b.header("iLink-App-Id", APP_ID)
        b.header("iLink-App-ClientVersion", CLIENT_VERSION.toString())
        b.header("X-WECHAT-UIN", wechatUin())
    }

    private fun baseInfo(): JSONObject = JSONObject()
        .put("channel_version", CHANNEL_VERSION)
        .put("bot_agent", BOT_AGENT)

    private fun parseObj(text: String): JSONObject =
        if (text.isBlank()) JSONObject() else runCatching { JSONObject(text) }.getOrElse { throw IOException("bad json") }

    // ---- scan-bind --------------------------------------------------------

    fun requestQrCode(localTokens: List<String> = emptyList()): QrInfo {
        val body = JSONObject().put("local_token_list", JSONArray(localTokens.filter { it.isNotBlank() }))
        val o = parseObj(post("/ilink/bot/get_bot_qrcode?bot_type=3", body, auth = false, timeoutSec = 15))
        val qr = o.optString("qrcode")
        val content = o.optString("qrcode_img_content")
        if (qr.isBlank() || content.isBlank()) throw IOException("qrcode missing")
        return QrInfo(qr, content)
    }

    /** Long-poll scan status (~35s). Any failure/timeout is the caller's "wait". */
    fun pollQrStatus(qrcode: String, verifyCode: String? = null, host: String? = null): QrStatus {
        val hostBase = host?.takeIf { it.isNotBlank() }?.let { "https://$it" } ?: DEFAULT_BASE
        val c = IlinkClient(hostBase, null)
        val q = java.net.URLEncoder.encode(qrcode, "UTF-8")
        var path = "/ilink/bot/get_qrcode_status?qrcode=$q"
        if (!verifyCode.isNullOrBlank()) path += "&verify_code=" + java.net.URLEncoder.encode(verifyCode, "UTF-8")
        val o = parseObj(c.get(path, 40))
        return QrStatus(
            status = o.optString("status", "wait"),
            botToken = o.optString("bot_token"),
            baseUrl = o.optString("baseurl"),
            botId = o.optString("ilink_bot_id"),
            userId = o.optString("ilink_user_id"),
            redirectHost = o.optString("redirect_host"),
        )
    }

    // ---- receive ----------------------------------------------------------

    fun getUpdates(cursor: String, timeoutMs: Long = 35_000): UpdatesResult {
        val body = JSONObject()
            .put("get_updates_buf", cursor)
            .put("base_info", baseInfo())
        val timeoutSec = ((timeoutMs + 5_000) / 1000).coerceAtLeast(15)
        val o = parseObj(post("/ilink/bot/getupdates", body, auth = true, timeoutSec = timeoutSec))
        val ret = o.optInt("ret", 0)
        val errcode = o.optInt("errcode", 0)
        val msgs = mutableListOf<InboundMsg>()
        o.optJSONArray("msgs")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { msgs.add(parseMsg(it)) }
        }
        return UpdatesResult(
            ok = ret == 0 && errcode == 0,
            ret = ret,
            errcode = errcode,
            errmsg = o.optString("errmsg"),
            cursor = o.optString("get_updates_buf"),
            timeoutMs = o.optLong("longpolling_timeout_ms", timeoutMs),
            msgs = msgs,
        )
    }

    private fun parseMsg(o: JSONObject): InboundMsg {
        var text = ""
        var kind = "other"
        var quote = ""
        var quoteSvrId = ""
        var media: InboundMedia? = null
        o.optJSONArray("item_list")?.let { a ->
            for (i in 0 until a.length()) {
                val it = a.optJSONObject(i) ?: continue
                when (it.optInt("type")) {
                    1 -> {
                        val t = it.optJSONObject("text_item")?.optString("text").orEmpty()
                        if (t.isNotEmpty() && text.isEmpty()) { text = t; kind = "text" }
                    }
                    2 -> {
                        if (media == null) {
                            val img = it.optJSONObject("image_item")
                            val m = img?.optJSONObject("media")
                            media = InboundMedia(
                                kind = "image",
                                fullUrl = m?.optString("full_url").orEmpty(),
                                encryptQueryParam = m?.optString("encrypt_query_param").orEmpty(),
                                mediaAesKey = m?.optString("aes_key").orEmpty(),
                                imageAesKey = img?.optString("aeskey").orEmpty(),
                            )
                            if (kind == "other") kind = "image"
                        }
                    }
                    3 -> {
                        val voice = it.optJSONObject("voice_item")
                        val t = voice?.optString("text").orEmpty()
                        if (t.isNotEmpty() && text.isEmpty()) { text = t; kind = "voice" }
                        if (media == null && voice?.optJSONObject("media") != null) {
                            val m = voice.optJSONObject("media")
                            media = InboundMedia(
                                kind = "voice",
                                fullUrl = m?.optString("full_url").orEmpty(),
                                encryptQueryParam = m?.optString("encrypt_query_param").orEmpty(),
                                mediaAesKey = m?.optString("aes_key").orEmpty(),
                                voiceFormat = voice.optInt("encode_type", 0),
                            )
                            if (kind == "other" && t.isEmpty()) kind = "voice_media"
                        }
                    }
                    4 -> {
                        if (media == null) {
                            val f = it.optJSONObject("file_item")
                            val m = f?.optJSONObject("media")
                            media = InboundMedia(
                                kind = "file",
                                fullUrl = m?.optString("full_url").orEmpty(),
                                encryptQueryParam = m?.optString("encrypt_query_param").orEmpty(),
                                mediaAesKey = m?.optString("aes_key").orEmpty(),
                                fileName = f?.optString("file_name").orEmpty(),
                            )
                            if (kind == "other") kind = "file"
                        }
                    }
                    5 -> {
                        if (media == null) {
                            val v = it.optJSONObject("video_item")
                            val m = v?.optJSONObject("media")
                            media = InboundMedia(
                                kind = "video",
                                fullUrl = m?.optString("full_url").orEmpty(),
                                encryptQueryParam = m?.optString("encrypt_query_param").orEmpty(),
                                mediaAesKey = m?.optString("aes_key").orEmpty(),
                            )
                            if (kind == "other") kind = "video"
                        }
                    }
                    else -> {}
                }
                // [WeChat v2] Quoted/referenced message: inline text item wins,
                // otherwise ref_msg.title is used as a short fallback.
                if (quote.isEmpty() || quoteSvrId.isEmpty()) {
                    it.optJSONObject("ref_msg")?.let { ref ->
                        val quoted = ref.optJSONObject("message_item")
                        if (quoted != null && quoted.optInt("type") == 1) {
                            val t = quoted.optJSONObject("text_item")?.optString("text").orEmpty()
                            if (t.isNotBlank() && quote.isEmpty()) quote = t
                        }
                        if (quote.isEmpty()) {
                            val t = ref.optString("title").orEmpty()
                            if (t.isNotBlank()) quote = t
                        }
                        if (quoteSvrId.isEmpty()) {
                            quoteSvrId = ref.opt("svr_id")?.toString()?.trim().orEmpty()
                        }
                    }
                }
            }
        }
        return InboundMsg(
            messageId = o.optString("message_id"),
            fromUserId = o.optString("from_user_id"),
            toUserId = o.optString("to_user_id"),
            contextToken = o.optString("context_token"),
            text = text,
            kind = kind,
            messageType = o.optInt("message_type"),
            messageState = o.optInt("message_state"),
            groupId = o.optString("group_id"),
            createTimeMs = o.optLong("create_time_ms"),
            quoteText = quote.take(2000),
            quoteSvrId = quoteSvrId.take(64),
            media = media,
        )
    }

    /** [WeChat v2] Download raw (still encrypted) bytes from a WeChat CDN URL. */
    fun downloadBytes(url: String, maxBytes: Long = 25L * 1024 * 1024): ByteArray {
        val b = Request.Builder().url(url).get()
        commonHeaders(b)
        shortClient(60).newCall(b.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty body")
            val declared = body.contentLength()
            if (declared > maxBytes) throw IOException("media too large")
            val bytes = body.bytes()
            if (bytes.size > maxBytes) throw IOException("media too large")
            return bytes
        }
    }

    // ---- send -------------------------------------------------------------

    fun sendText(toUserId: String, contextToken: String, text: String): SendResult {
        val msg = JSONObject()
            .put("from_user_id", "")
            .put("to_user_id", toUserId)
            .put("client_id", "doro-android:" + System.currentTimeMillis() + "-" + randomHex(8))
            .put("message_type", 2)
            .put("message_state", 2)
            .put("context_token", contextToken)
            .put(
                "item_list",
                JSONArray().put(JSONObject().put("type", 1).put("text_item", JSONObject().put("text", text))),
            )
        val body = JSONObject().put("msg", msg).put("base_info", baseInfo())
        val raw = post("/ilink/bot/sendmessage", body, auth = true, timeoutSec = 15)
        if (raw.isBlank()) return SendResult(false, -999, "")
        val o = parseObj(raw)
        val ret = o.optInt("ret", 0)
        return SendResult(ret == 0 && o.optInt("errcode", 0) == 0, ret, o.optString("message_id"))
    }

    fun sendTextChunked(toUserId: String, contextToken: String, text: String): SendResult {
        var last = SendResult(false, 0, "")
        for (chunk in chunkText(text)) {
            last = sendText(toUserId, contextToken, chunk)
            if (!last.ok) return last
        }
        return last
    }

    // ---- typing / lifecycle ----------------------------------------------

    fun getTypingTicket(userId: String, contextToken: String?): String? {
        return runCatching {
            val body = JSONObject().put("ilink_user_id", userId).put("base_info", baseInfo())
            if (!contextToken.isNullOrBlank()) body.put("context_token", contextToken)
            val o = parseObj(post("/ilink/bot/getconfig", body, auth = true, timeoutSec = 10))
            if (o.optInt("ret", 0) == 0) o.optString("typing_ticket").takeIf { it.isNotBlank() } else null
        }.getOrNull()
    }

    fun sendTyping(userId: String, ticket: String, typing: Boolean) {
        runCatching {
            val body = JSONObject()
                .put("ilink_user_id", userId)
                .put("typing_ticket", ticket)
                .put("status", if (typing) 1 else 2)
                .put("base_info", baseInfo())
            post("/ilink/bot/sendtyping", body, auth = true, timeoutSec = 10)
        }
    }

    fun notifyStart() = runCatching { post("/ilink/bot/msg/notifystart", JSONObject().put("base_info", baseInfo()), true, 10); true }.getOrDefault(false)

    fun notifyStop() = runCatching { post("/ilink/bot/msg/notifystop", JSONObject().put("base_info", baseInfo()), true, 10); true }.getOrDefault(false)

    companion object {
        const val DEFAULT_BASE = "https://ilinkai.weixin.qq.com"
        const val CHANNEL_VERSION = "3.0.0"
        const val BOT_AGENT = "DoroMinis/1.0"
        const val CLIENT_VERSION = 196608 // 3.0.0 -> 0x030000
        private const val APP_ID = "bot"

        private val rng = SecureRandom()

        fun wechatUin(): String {
            val v = rng.nextInt().toLong() and 0xFFFFFFFFL
            return java.util.Base64.getEncoder().encodeToString(v.toString().toByteArray(Charsets.UTF_8))
        }

        private fun randomHex(n: Int): String {
            val b = ByteArray(n)
            rng.nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }

        @Volatile private var shortCached: OkHttpClient? = null
        @Volatile private var longCached: OkHttpClient? = null
        @Volatile private var longTimeoutSec: Long = 0

        private fun shortClient(timeoutSec: Long): OkHttpClient {
            val base = shortCached ?: OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build().also { shortCached = it }
            return base
        }

        private fun longPollClient(timeoutSec: Long): OkHttpClient {
            synchronized(this) {
                if (longCached == null || longTimeoutSec != timeoutSec) {
                    longCached = OkHttpClient.Builder()
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(timeoutSec, TimeUnit.SECONDS)
                        .writeTimeout(15, TimeUnit.SECONDS)
                        .callTimeout(timeoutSec + 15, TimeUnit.SECONDS)
                        .build()
                    longTimeoutSec = timeoutSec
                }
                return longCached!!
            }
        }

        /** Split on code points so we never cut an emoji in half. */
        fun chunkText(text: String, limit: Int = 4000): List<String> {
            val t = text.trim()
            if (t.isEmpty()) return emptyList()
            if (t.length <= limit) return listOf(t)
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < t.length) {
                val cp = t.codePointAt(i)
                val s = String(Character.toChars(cp))
                if (sb.length + s.length > limit) {
                    out.add(sb.toString())
                    sb.clear()
                }
                sb.append(s)
                i += Character.charCount(cp)
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
            return out
        }
    }
}
