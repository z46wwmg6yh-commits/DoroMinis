package com.openminis.app.persona

import android.content.Context

/**
 * [Doro fusion / Ultra per-session persona override] Local SharedPreferences
 * store (`session_persona_prefs`, one JSON string). No Room, no schema change.
 */
object SessionPersonaStore {

    private const val PREFS = "session_persona_prefs"
    private const val KEY = "overrides_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): Map<String, String> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull()
        return runCatching { SessionPersonaPolicy.decode(raw) }.getOrDefault(emptyMap())
    }

    private fun save(context: Context, map: Map<String, String>): Boolean = runCatching {
        prefs(context).edit()
            .putString(KEY, SessionPersonaPolicy.encode(map))
            .commit()
    }.getOrDefault(false)

    fun set(context: Context, sessionId: String, text: String): Boolean =
        save(context, SessionPersonaPolicy.set(all(context), sessionId, text))

    fun remove(context: Context, sessionId: String): Boolean = set(context, sessionId, "")

    /** Prompt fragment for this session, or null when it has no override. */
    fun resolve(context: Context, sessionId: String?): String? =
        runCatching { SessionPersonaPolicy.fragment(SessionPersonaPolicy.get(all(context), sessionId)) }
            .getOrNull()
}
