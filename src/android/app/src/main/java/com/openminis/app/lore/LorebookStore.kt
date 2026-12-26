package com.openminis.app.lore

import android.content.Context

/**
 * [Doro fusion / Ultra world book] Local store for lorebook entries
 * (SharedPreferences `lorebook_prefs`, one JSON string). No Room, no DB
 * version change, nothing leaves the device except as part of the normal
 * system prompt sent to the model the user chose.
 */
object LorebookStore {

    private const val PREFS = "lorebook_prefs"
    private const val KEY_ENTRIES = "entries_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<LorebookPolicy.Entry> {
        val raw = runCatching { prefs(context).getString(KEY_ENTRIES, null) }.getOrNull()
        return runCatching { LorebookPolicy.decode(raw) }.getOrDefault(emptyList())
    }

    fun save(context: Context, entries: List<LorebookPolicy.Entry>): Boolean = runCatching {
        prefs(context).edit()
            .putString(KEY_ENTRIES, LorebookPolicy.encode(entries))
            .commit()
    }.getOrDefault(false)

    /** Insert or replace by id (keeps list order for updates, appends new ones). */
    fun upsert(context: Context, entry: LorebookPolicy.Entry): Boolean {
        val clean = LorebookPolicy.sanitizeEntry(entry) ?: return false
        val cur = load(context)
        val idx = cur.indexOfFirst { it.id == clean.id }
        val next = if (idx >= 0) cur.toMutableList().also { it[idx] = clean } else cur + clean
        return save(context, next)
    }

    fun delete(context: Context, id: String): Boolean =
        save(context, load(context).filter { it.id != id })

    fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        save(context, load(context).map { if (it.id == id) it.copy(enabled = enabled) else it })

    fun clear(context: Context): Boolean = save(context, emptyList())

    fun newId(): String = "lb_" + System.currentTimeMillis().toString(36) +
        (100 + (System.nanoTime() % 900)).toString(36)

    /** System-prompt fragment for [text], or null when nothing matches. */
    fun resolve(context: Context, text: String?): String? =
        runCatching { LorebookPolicy.fragmentFor(load(context), text) }.getOrNull()
}
