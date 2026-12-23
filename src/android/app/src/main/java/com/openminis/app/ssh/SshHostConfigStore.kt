package com.openminis.app.ssh

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Rikka SSH workspace] Local persistence for READ-ONLY host
 * metadata: one SharedPreferences string. No Room table, no DB version bump,
 * no file in the user-visible storage, no keychain/keystore access.
 *
 * Boundaries (the settings section footer says the same in the app):
 *  - only alias / host / port / user / note are written; there is no field for
 *    a password, key or passphrase, so none can be stored here;
 *  - NOTHING is connected: no socket, no ssh binary, no foreground service;
 *  - a stored entry that no longer validates is dropped on load instead of
 *    being repaired into something the user did not write.
 */
object SshHostConfigStore {
    private const val PREFS = "ssh_hosts_prefs"
    private const val KEY_HOSTS = "hosts_v1"
    private const val FORMAT_VERSION = 1

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Never throws: a missing or corrupt value yields an empty list. */
    fun load(context: Context): List<SshHost> =
        decode(runCatching { prefs(context).getString(KEY_HOSTS, null) }.getOrNull())

    private fun save(context: Context, hosts: List<SshHost>) {
        runCatching { prefs(context).edit().putString(KEY_HOSTS, encode(hosts)).apply() }
    }

    /** Result of one template import, for the confirmation text. */
    data class ImportOutcome(
        val hosts: List<SshHost>,
        val added: Int,
        val duplicates: Int,
        val overLimit: Int,
        val rejected: List<SshHostPolicy.Rejected>,
    )

    /**
     * Parse pasted template text, merge with the stored list and persist.
     * Credential-looking lines end up in [ImportOutcome.rejected] and are NOT
     * stored anywhere.
     */
    fun importTemplate(context: Context, text: String): ImportOutcome {
        val parse = SshHostPolicy.parseTemplate(text)
        val merged = SshHostPolicy.merge(load(context), parse.accepted)
        if (merged.added > 0) save(context, merged.hosts)
        return ImportOutcome(
            hosts = merged.hosts,
            added = merged.added,
            duplicates = merged.duplicates,
            overLimit = merged.overLimit,
            rejected = parse.rejected,
        )
    }

    /** Remove one entry by alias. Returns the list after removal. */
    fun remove(context: Context, alias: String): List<SshHost> {
        val next = SshHostPolicy.remove(load(context), alias)
        save(context, next)
        return next
    }

    /** Drop the whole stored host list. */
    fun clear(context: Context) {
        save(context, emptyList())
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encode(hosts: List<SshHost>): String {
        val arr = JSONArray()
        for (h in hosts) {
            arr.put(
                JSONObject()
                    .put("alias", h.alias)
                    .put("host", h.host)
                    .put("port", h.port)
                    .put("user", h.user)
                    .put("note", h.note),
            )
        }
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("hosts", arr)
            .toString()
    }

    internal fun decode(raw: String?): List<SshHost> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (root.optInt("v", -1) != FORMAT_VERSION) return emptyList()
        val arr = root.optJSONArray("hosts") ?: return emptyList()
        val out = ArrayList<SshHost>(arr.length().coerceAtMost(SshHostPolicy.MAX_HOSTS))
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= SshHostPolicy.MAX_HOSTS) break
            val o = arr.optJSONObject(i) ?: continue
            val entry = SshHostPolicy.normalize(
                SshHost(
                    alias = o.optString("alias", ""),
                    host = o.optString("host", ""),
                    port = o.optInt("port", SshHostPolicy.DEFAULT_PORT),
                    user = o.optString("user", ""),
                    note = o.optString("note", ""),
                ),
            )
            // Entries carrying a credential-looking string are dropped, so a
            // hand-edited prefs file cannot smuggle a secret into this store.
            if (SshHostPolicy.looksLikeCredential(entry.alias) ||
                SshHostPolicy.looksLikeCredential(entry.note)
            ) continue
            if (SshHostPolicy.validate(entry) != null) continue
            if (!seen.add(entry.alias.lowercase())) continue
            out.add(entry)
        }
        return out
    }
}
