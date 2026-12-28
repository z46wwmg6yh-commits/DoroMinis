package com.openminis.app.feed

import android.content.Context

/**
 * [Doro fusion / Feed] Local SharedPreferences store for the activity feed
 * (`doro_feed_prefs`, one JSON string). Best-effort: never throws.
 */
object FeedStore {

    private const val PREFS = "doro_feed_prefs"
    private const val KEY = "events_json"
    private val lock = Any()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<FeedPolicy.Event> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull()
        return runCatching { FeedPolicy.decode(raw) }.getOrDefault(emptyList())
    }

    /** Append one event (newest last). Safe to call from any thread. */
    fun record(context: Context, kind: String, text: String) {
        runCatching {
            synchronized(lock) {
                val next = FeedPolicy.add(load(context), kind, text)
                prefs(context).edit().putString(KEY, FeedPolicy.encode(next)).apply()
            }
        }
    }

    fun clear(context: Context) {
        runCatching { prefs(context).edit().remove(KEY).apply() }
    }
}
