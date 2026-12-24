package com.openminis.app.ssh

import android.content.Context

/**
 * [Doro fusion] Per-alias SSH connection data: encrypted password (Keystore)
 * and the confirmed host-key fingerprint (trust on first use). App-private
 * prefs; nothing is uploaded anywhere.
 */
object SshConnectPrefs {
    private const val PREFS = "ssh_connect_prefs"
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun password(context: Context, alias: String): String? =
        SshKeyCrypto.decrypt(prefs(context).getString("pw:$alias", null))

    fun setPassword(context: Context, alias: String, password: String) {
        val enc = SshKeyCrypto.encrypt(password)
        if (enc == null) prefs(context).edit().remove("pw:$alias").apply()
        else prefs(context).edit().putString("pw:$alias", enc).apply()
    }

    fun fingerprint(context: Context, alias: String): String? =
        prefs(context).getString("fp:$alias", null)?.ifBlank { null }

    fun setFingerprint(context: Context, alias: String, fingerprint: String) {
        prefs(context).edit().putString("fp:$alias", fingerprint).apply()
    }
}
