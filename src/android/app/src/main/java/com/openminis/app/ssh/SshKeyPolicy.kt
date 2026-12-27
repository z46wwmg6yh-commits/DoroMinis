package com.openminis.app.ssh

/**
 * [Doro fusion] Pure-JVM policy for pasted SSH private keys.
 *
 * Only validates/normalises text — nothing here touches the network, the
 * filesystem or the keystore. The key is stored encrypted by
 * [SshConnectPrefs] (Android Keystore, see [SshKeyCrypto]) and never logged.
 */
object SshKeyPolicy {

    const val MAX_PEM_CHARS = 16_384

    enum class Error {
        EMPTY,
        TOO_LONG,
        IS_PUBLIC_KEY,
        NOT_PRIVATE_KEY,
    }

    data class Info(val type: String, val encrypted: Boolean)

    fun normalize(raw: String): String =
        raw.replace("\r\n", "\n").replace('\r', '\n').trim().take(MAX_PEM_CHARS) + "\n"

    /** A single-line public key pasted by mistake (ssh-rsa AAAA…, ssh-ed25519 …). */
    fun looksLikePublicKey(raw: String): Boolean {
        val t = raw.trim()
        return t.startsWith("ssh-rsa ") || t.startsWith("ssh-ed25519 ") ||
            t.startsWith("ssh-dss ") || t.startsWith("ecdsa-sha2-")
    }

    private val beginRe = Regex("-----BEGIN ([A-Z0-9 ]*)PRIVATE KEY-----")
    private val endRe = Regex("-----END ([A-Z0-9 ]*)PRIVATE KEY-----")

    /**
     * Key type + whether the PEM says it is encrypted. Null when the text has
     * no BEGIN/END PRIVATE KEY armour.
     */
    fun info(raw: String): Info? {
        val t = raw.replace("\r\n", "\n").replace('\r', '\n')
        val b = beginRe.find(t) ?: return null
        if (!endRe.containsMatchIn(t)) return null
        val label = b.groupValues[1].trim()
        val type = when {
            label.contains("RSA") -> "RSA"
            label.contains("EC") -> "EC"
            label.contains("OPENSSH") -> "OpenSSH"
            label.contains("DSA") -> "DSA"
            label.contains("ENCRYPTED") -> "PKCS#8"
            else -> "PKCS#8"
        }
        val encrypted = label.contains("ENCRYPTED") || t.contains("Proc-Type: 4,ENCRYPTED")
        return Info(type, encrypted)
    }

    fun validate(raw: String?): Error? {
        if (raw.isNullOrBlank()) return Error.EMPTY
        if (raw.length > MAX_PEM_CHARS) return Error.TOO_LONG
        if (looksLikePublicKey(raw)) return Error.IS_PUBLIC_KEY
        if (info(raw) == null) return Error.NOT_PRIVATE_KEY
        return null
    }
}
