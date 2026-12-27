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

    /** Keystore-encrypted private key PEM for this alias, or null. */
    fun privateKey(context: Context, alias: String): String? =
        SshKeyCrypto.decrypt(prefs(context).getString("pk:$alias", null))?.ifBlank { null }

    /** Stores (or with blank/null removes) the private key; never stores an invalid PEM. */
    fun setPrivateKey(context: Context, alias: String, pem: String?) {
        val clean = pem?.let { SshKeyPolicy.normalize(it) }?.trim().orEmpty()
        if (clean.isEmpty() || SshKeyPolicy.validate(clean) != null) {
            prefs(context).edit().remove("pk:$alias").apply()
            return
        }
        val enc = SshKeyCrypto.encrypt(clean)
        if (enc == null) prefs(context).edit().remove("pk:$alias").apply()
        else prefs(context).edit().putString("pk:$alias", enc).apply()
    }

    /** Keystore-encrypted passphrase for an encrypted private key, or null. */
    fun keyPassphrase(context: Context, alias: String): String? =
        SshKeyCrypto.decrypt(prefs(context).getString("kp:$alias", null))?.ifBlank { null }

    fun setKeyPassphrase(context: Context, alias: String, passphrase: String?) {
        val v = passphrase.orEmpty()
        if (v.isEmpty()) {
            prefs(context).edit().remove("kp:$alias").apply()
            return
        }
        val enc = SshKeyCrypto.encrypt(v)
        if (enc == null) prefs(context).edit().remove("kp:$alias").apply()
        else prefs(context).edit().putString("kp:$alias", enc).apply()
    }

    fun fingerprint(context: Context, alias: String): String? =
        prefs(context).getString("fp:$alias", null)?.ifBlank { null }

    fun setFingerprint(context: Context, alias: String, fingerprint: String) {
        prefs(context).edit().putString("fp:$alias", fingerprint).apply()
    }
}
