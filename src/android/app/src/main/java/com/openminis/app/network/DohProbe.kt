package com.openminis.app.network

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice only] Explicit, user-tapped
 * RFC 8484 reachability probe for one DoH endpoint.
 *
 * Same shape as the Rikka `DoHTester`: a fixed `example.org` A query (id
 * 0x1a2b, RD=1 — no user data, no name from the device), base64url-encoded
 * without padding and sent as a single HTTPS GET `?dns=…` with
 * `Accept: application/dns-message`. Latency is measured end to end; any
 * failure (offline, blocked, malformed, HTTP error) returns null so the UI
 * shows untested instead of a fake number.
 *
 * Runs only when the screen calls [probeLatencyMs] from a button tap — no
 * LaunchedEffect, no polling, no background call. The request goes through
 * the existing NetworkUrlRequest with the app default tag, so it follows the
 * user's current Settings > Network route and never creates its own client
 * (no new egress path, no credentials, no cookies). The stored selection does
 * NOT enable or apply DoH anywhere.
 */
object DohProbe {

    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val READ_TIMEOUT_MS = 3_000
    private const val MIN_DNS_MESSAGE_BYTES = 12

    /** 12 byte header + "example" + "org" + root + QTYPE=A QCLASS=IN. */
    private val QUERY: ByteArray = byteArrayOf(
        0x1a, 0x2b, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x07, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
        'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
        0x03, 'o'.code.toByte(), 'r'.code.toByte(), 'g'.code.toByte(),
        0x00,
        0x00, 0x01, 0x00, 0x01,
    )

    /** Constant base64url (no padding) of [QUERY]: GisBAAABAAAAAAAAB2V4YW1wbGUDb3JnAAABAAE */
    val QUERY_BASE64URL: String = base64Url(QUERY)

    fun queryBytes(): ByteArray = QUERY.copyOf()

    /** RFC 4648 §5 alphabet, no padding. Pure so a unit test can pin the constant. */
    internal fun base64Url(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val sb = StringBuilder((bytes.size * 4 + 2) / 3)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xff
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else -1
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else -1
            sb.append(alphabet[b0 shr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
            if (b1 >= 0) sb.append(alphabet[((b1 and 0x0f) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)])
            if (b2 >= 0) sb.append(alphabet[b2 and 0x3f])
            i += 3
        }
        return sb.toString()
    }

    /**
     * The exact GET URL for [template], or null when the template is rejected
     * by [DohLocalPresets.normalize]. Pure: nothing is sent here.
     */
    fun probeUrl(template: String?): String? {
        val normalized = DohLocalPresets.normalize(template) ?: return null
        return "$normalized?dns=$QUERY_BASE64URL"
    }

    /**
     * One timed probe. Call from a background dispatcher. Returns the round
     * trip in milliseconds, or null on any failure / non-DNS response.
     */
    fun probeLatencyMs(template: String?): Long? {
        val url = probeUrl(template) ?: return null
        val started = System.nanoTime()
        return try {
            NetworkUrlRequest.open(
                tag = NetworkHttp.DEFAULT_TAG,
                url = url,
                method = "GET",
                headers = mapOf("Accept" to "application/dns-message"),
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ).use { resp ->
                if (resp.code != 200) return null
                val bytes = resp.body().use { it.readBytes() }
                if (bytes.size < MIN_DNS_MESSAGE_BYTES) return null
                ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
