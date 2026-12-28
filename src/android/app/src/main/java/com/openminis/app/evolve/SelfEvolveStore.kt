package com.openminis.app.evolve

import android.content.Context

/**
 * [Doro fusion / Ultra self-evolution] Local SharedPreferences store
 * (`self_evolve_prefs`, one JSON string). No Room, no schema change.
 */
object SelfEvolveStore {

    private const val PREFS = "self_evolve_prefs"
    private const val KEY_NOTES = "notes_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<SelfEvolvePolicy.Note> {
        val raw = runCatching { prefs(context).getString(KEY_NOTES, null) }.getOrNull()
        return runCatching { SelfEvolvePolicy.decode(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, notes: List<SelfEvolvePolicy.Note>): Boolean = runCatching {
        prefs(context).edit().putString(KEY_NOTES, SelfEvolvePolicy.encode(notes)).commit()
    }.getOrDefault(false)

    /** Returns the note count after adding, or null when the text was blank. */
    fun add(context: Context, text: String): Int? {
        val next = SelfEvolvePolicy.add(load(context), text) ?: return null
        save(context, next)
        // [Doro fusion / Feed] local activity record
        com.openminis.app.feed.FeedStore.record(context, "evolve", next.last().text)
        return next.size
    }

    fun remove(context: Context, id: String): Boolean = save(context, SelfEvolvePolicy.remove(load(context), id))

    fun clear(context: Context): Boolean = save(context, emptyList())

    /** System-prompt fragment, or null when there are no notes. */
    fun resolve(context: Context): String? =
        runCatching { SelfEvolvePolicy.fragment(load(context)) }.getOrNull()
}
