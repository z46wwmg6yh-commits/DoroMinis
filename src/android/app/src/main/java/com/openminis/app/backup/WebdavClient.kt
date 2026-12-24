package com.openminis.app.backup

import android.content.Context
import com.openminis.app.network.DohAppDns
import com.openminis.app.ssh.SshKeyCrypto
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * [Doro fusion] Minimal manual WebDAV client: PUT / GET / PROPFIND-free check
 * against a user-configured collection URL. Password is stored
 * Android-Keystore-encrypted (SshKeyCrypto). Requests go through
 * [DohAppDns.client] so the optional in-app DoH toggle applies to them.
 * Nothing runs automatically; only explicit taps call these functions.
 */
object WebdavClient {
    private const val PREFS = "webdav_prefs"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun url(context: Context): String = prefs(context).getString("url", "").orEmpty()
    fun user(context: Context): String = prefs(context).getString("user", "").orEmpty()
    fun password(context: Context): String = SshKeyCrypto.decrypt(prefs(context).getString("pw", null)).orEmpty()

    fun save(context: Context, url: String, user: String, password: String) {
        val e = prefs(context).edit().putString("url", url.trim().trimEnd('/')).putString("user", user.trim())
        if (password.isNotEmpty()) {
            val enc = SshKeyCrypto.encrypt(password)
            if (enc != null) e.putString("pw", enc)
        }
        e.apply()
    }

    data class Outcome(val ok: Boolean, val text: String)

    private fun target(base: String, path: String) = base.trimEnd('/') + "/" + path.trimStart('/')

    fun upload(context: Context, path: String, bytes: ByteArray, contentType: String = "application/json"): Outcome {
        val base = url(context)
        if (base.isBlank()) return Outcome(false, "未配置 WebDAV 地址")
        val reqB = Request.Builder().url(target(base, path))
            .put(bytes.toRequestBody(contentType.toMediaType()))
        val u = user(context); val p = password(context)
        if (u.isNotEmpty()) reqB.header("Authorization", Credentials.basic(u, p))
        return runCatching {
            DohAppDns.client(context).newCall(reqB.build()).execute().use { r ->
                Outcome(r.isSuccessful, "HTTP ${r.code}")
            }
        }.getOrElse { Outcome(false, "失败：" + (it.message ?: it.javaClass.simpleName)) }
    }

    fun download(context: Context, path: String): Pair<Boolean, ByteArray?> {
        val base = url(context)
        if (base.isBlank()) return false to null
        val reqB = Request.Builder().url(target(base, path)).get()
        val u = user(context); val p = password(context)
        if (u.isNotEmpty()) reqB.header("Authorization", Credentials.basic(u, p))
        return runCatching {
            DohAppDns.client(context).newCall(reqB.build()).execute().use { r ->
                if (!r.isSuccessful) return@use false to null
                true to (r.body?.bytes())
            }
        }.getOrDefault(false to null)
    }
}
