package com.openminis.app.network

import java.net.URI

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice only] The well-known public
 * DoH endpoints as display data, plus the URL template check.
 *
 * Deliberate limits:
 *  - Nothing here resolves, connects or installs a resolver. The selection
 *    stored by [DohLocalPrefs] is a LOCAL record only: it does not enable
 *    DoH, does not change the system / app DNS path, does not touch
 *    NetworkSettings / NetworkHub / any route, and does not affect any HTTP
 *    client built by the app.
 *  - The operator IPs are the ones each service publishes for bootstrap
 *    documentation; they are shown as text and are never dialled by this
 *    module.
 *  - Template validation is https-only, no userinfo, no query, no fragment.
 */
object DohLocalPresets {

    data class Preset(
        val id: String,
        val label: String,
        val url: String,
        val bootstrapIps: List<String>,
    )

    val ALL: List<Preset> = listOf(
        Preset("alidns", "AliDNS", "https://dns.alidns.com/dns-query", listOf("223.5.5.5", "223.6.6.6")),
        Preset("cloudflare", "Cloudflare (one.one.one.one)", "https://one.one.one.one/dns-query", listOf("1.1.1.1", "1.0.0.1")),
        Preset("cloudflare-dns", "Cloudflare (cloudflare-dns.com)", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
        Preset("google", "Google", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
        Preset("quad9", "Quad9", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
    )

    /** Default preset id shown as a hint in the UI; nothing is selected until the user picks. */
    const val DEFAULT_PRESET_ID = "alidns"

    const val MAX_URL_CHARS = 512

    fun byId(id: String?): Preset? = ALL.firstOrNull { it.id == id?.trim() }

    fun byUrl(url: String?): Preset? {
        val normalized = normalize(url) ?: return null
        return ALL.firstOrNull { it.url.equals(normalized, ignoreCase = true) || it.url.equals(normalized.trimEnd('/'), ignoreCase = true) }
    }

    /**
     * Accept a DoH template URL or return null. Rules: https scheme only, a
     * host, no userinfo, no query string (the RFC 8484 `?dns=` parameter is
     * added per probe, not stored), no fragment, no whitespace, a non-root
     * path (…/dns-query), and at most [MAX_URL_CHARS] characters.
     */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_URL_CHARS) return null
        if (!text.startsWith("https://", ignoreCase = true)) return null
        if (text.any { it.isWhitespace() }) return null
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        if (uri.query != null || uri.fragment != null) return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) return null
        if (uri.port != -1 && uri.port != 443) return null
        val path = uri.path.orEmpty()
        if (path.isBlank() || path == "/") return null
        return text
    }

    fun isValid(raw: String?): Boolean = normalize(raw) != null
}
