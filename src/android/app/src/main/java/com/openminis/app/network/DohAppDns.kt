package com.openminis.app.network

import android.content.Context
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * [Doro fusion] In-app DoH resolver (RFC 8484, POST application/dns-message).
 *
 * Scope, by user decision: ONLY DoroMinis' own new HTTP clients built by
 * [client] (WebDAV / cloud-sync / the self check below) use this resolver, and
 * only while the explicit toggle (default off) is on. System DNS, Private DNS,
 * Wi-Fi settings and other app code paths are untouched. On any DoH failure it
 * falls back to the system resolver.
 */
object DohAppDns {
    private const val PREFS = "doh_app_prefs"
    private const val KEY_ENABLED = "doh_app_enabled"

    /**
     * [Doro fusion / DoH global] Application context captured once in
     * MinisApp.onCreate so the shared HTTP path (NetworkHttp.client) can apply
     * DoH without threading a Context through every call site. Null until
     * install(); nothing is enabled until then.
     */
    @Volatile private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The DoH Dns when the toggle is on and an endpoint is selected, else null. */
    fun globalDns(): Dns? {
        val ctx = appContext ?: return null
        return if (isEnabled(ctx) && !endpointUrl(ctx).isNullOrBlank()) dnsFor(ctx) else null
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** URL of the selected DoH endpoint (from the existing local selection). */
    fun endpointUrl(context: Context): String? =
        DohLocalPrefs.load(context).selectedUrl

    /** OkHttp Dns that asks the selected DoH endpoint when enabled. */
    fun dnsFor(context: Context): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!isEnabled(context)) return Dns.SYSTEM.lookup(hostname)
            val url = endpointUrl(context) ?: return Dns.SYSTEM.lookup(hostname)
            val viaDoh = runCatching { resolveA(hostname, url) }.getOrNull()
            return if (!viaDoh.isNullOrEmpty()) viaDoh else Dns.SYSTEM.lookup(hostname)
        }
    }

    /** OkHttp client whose DNS goes through DoH (when toggled) + normal TLS. */
    fun client(context: Context, builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient =
        builder
            .dns(dnsFor(context))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()

    /** One explicit A-record lookup through the DoH endpoint; for the self check. */
    fun checkLookup(host: String, url: String): List<String> = resolveA(host, url).map { it.hostAddress ?: "?" }

    // ---- RFC 8484 over HTTPS POST ------------------------------------------

    private fun buildQuery(name: String, id: Int): ByteArray {
        val out = ArrayList<Byte>(64)
        fun put16(v: Int) { out.add((v shr 8).toByte()); out.add(v.toByte()) }
        put16(id); put16(0x0100); put16(1); put16(0); put16(0); put16(0)
        for (label in name.trimEnd('.').split('.')) {
            if (label.isEmpty()) continue
            out.add(label.length.toByte())
            for (c in label) out.add(c.code.toByte())
        }
        out.add(0)
        put16(1) // A
        put16(1) // IN
        return out.toByteArray()
    }

    private fun skipName(msg: ByteArray, start: Int): Int {
        var i = start
        while (i < msg.size) {
            val len = msg[i].toInt() and 0xff
            if (len == 0) return i + 1
            if (len and 0xc0 == 0xc0) return i + 2
            i += len + 1
        }
        return msg.size
    }

    private fun resolveA(name: String, url: String): List<InetAddress> {
        if (!DohLocalPresets.normalize(url).let { it != null && it.equals(url.trim(), ignoreCase = true) }) {
            return emptyList()
        }
        val query = buildQuery(name, 0x2a3b)
        val http = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url)
            .post(query.toRequestBody("application/dns-message".toMediaType()))
            .header("Accept", "application/dns-message")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.bytes() ?: return emptyList()
            if (body.size < 12) return emptyList()
            val ancount = ((body[6].toInt() and 0xff) shl 8) or (body[7].toInt() and 0xff)
            var i = 12
            val qdcount = ((body[4].toInt() and 0xff) shl 8) or (body[5].toInt() and 0xff)
            repeat(qdcount) { i = skipName(body, i) + 4 }
            val result = ArrayList<InetAddress>()
            repeat(ancount) {
                if (i >= body.size) return@repeat
                i = skipName(body, i)
                if (i + 10 > body.size) return@repeat
                val type = ((body[i].toInt() and 0xff) shl 8) or (body[i + 1].toInt() and 0xff)
                val rdlen = ((body[i + 8].toInt() and 0xff) shl 8) or (body[i + 9].toInt() and 0xff)
                i += 10
                if (i + rdlen > body.size) return@repeat
                if (type == 1 && rdlen == 4) {
                    result.add(InetAddress.getByAddress(byteArrayOf(body[i], body[i + 1], body[i + 2], body[i + 3])))
                }
                i += rdlen
            }
            return result
        }
    }
}
