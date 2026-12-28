package io.github.nanomuse.hub

import android.content.Context

/**
 * [Doro fusion / hub approval gate] SharedPreferences store for the two
 * approval lists (`doro_hub_grants`):
 *  - `grants_json`  — devices the user approved on this phone;
 *  - `pending_json` — devices that asked for a task and were refused until
 *    the user decides.
 */
object HubGrantsStore {

    private const val PREFS = "doro_hub_grants"
    private const val KEY_GRANTS = "grants_json"
    private const val KEY_PENDING = "pending_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun grants(context: Context): List<HubGrantsPolicy.Grant> {
        val raw = runCatching { prefs(context).getString(KEY_GRANTS, null) }.getOrNull()
        return runCatching { HubGrantsPolicy.decodeGrants(raw) }.getOrDefault(emptyList())
    }

    fun pending(context: Context): List<HubGrantsPolicy.Pending> {
        val raw = runCatching { prefs(context).getString(KEY_PENDING, null) }.getOrNull()
        return runCatching { HubGrantsPolicy.decodePending(raw) }.getOrDefault(emptyList())
    }

    private fun saveGrants(context: Context, list: List<HubGrantsPolicy.Grant>) {
        runCatching {
            prefs(context).edit().putString(KEY_GRANTS, HubGrantsPolicy.encodeGrants(list)).apply()
        }
    }

    private fun savePending(context: Context, list: List<HubGrantsPolicy.Pending>) {
        runCatching {
            prefs(context).edit().putString(KEY_PENDING, HubGrantsPolicy.encodePending(list)).apply()
        }
    }

    fun isApproved(context: Context, deviceId: String?): Boolean =
        HubGrantsPolicy.isGranted(grants(context), deviceId)

    /** Approve a device (drops the pending row for it at the same time). */
    fun approve(context: Context, deviceId: String, name: String, now: Long = System.currentTimeMillis()) {
        saveGrants(context, HubGrantsPolicy.grant(grants(context), deviceId, name, now))
        savePending(context, HubGrantsPolicy.dropPending(pending(context), deviceId))
    }

    fun refuse(context: Context, deviceId: String) {
        savePending(context, HubGrantsPolicy.dropPending(pending(context), deviceId))
    }

    fun revoke(context: Context, deviceId: String) {
        saveGrants(context, HubGrantsPolicy.revoke(grants(context), deviceId))
    }

    /** Records that an unapproved device just sent a task (shown in settings). */
    fun noteRefused(context: Context, deviceId: String?, name: String?, text: String?, now: Long = System.currentTimeMillis()) {
        savePending(context, HubGrantsPolicy.notePending(pending(context), deviceId, name, text, now))
    }
}
