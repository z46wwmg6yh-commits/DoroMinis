package com.openminis.app.data

import android.content.Context
import com.openminis.app.agent.GroupChatPolicy

/**
 * [Doro fusion / Ultra AI group chat] Local SharedPreferences store for the
 * group chat settings. One JSON string under one key; no Room table, no
 * database version change.
 *
 * Defaults to [GroupChatPolicy.Config] (disabled, no members, sequential,
 * 2 rounds, seed 1). A corrupt or unknown-version record is dropped on read
 * and the default is returned. Saving only writes the settings record: it
 * does not create a session, call a model or send anything.
 */
object GroupChatPrefs {

    private const val PREFS = "ai_group_chat_prefs"
    private const val KEY_CONFIG = "config_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): GroupChatPolicy.Config {
        val raw = runCatching { prefs(context).getString(KEY_CONFIG, null) }.getOrNull()
        val decoded = runCatching { GroupChatPolicy.decode(raw) }.getOrNull()
        return decoded ?: GroupChatPolicy.Config()
    }

    /** Returns true only when the record was persisted synchronously. */
    fun save(context: Context, config: GroupChatPolicy.Config): Boolean =
        runCatching {
            prefs(context).edit()
                .putString(KEY_CONFIG, GroupChatPolicy.encode(config))
                .commit()
        }.getOrDefault(false)

    // ---- [Doro fusion] group chat trial history (local only) --------------

    data class Line(val at: Long, val topic: String, val round: Int, val name: String, val text: String, val sessionId: String)

    private const val KEY_HISTORY = "trial_history_json"
    private const val MAX_HISTORY = 80

    fun loadHistory(context: Context): List<Line> = runCatching {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("x"); if (t.isBlank()) null else Line(
                o.optLong("t"), o.optString("q"), o.optInt("r"), o.optString("n"), t, o.optString("s"),
            )
        }
    }.getOrDefault(emptyList())

    fun appendHistory(context: Context, topic: String, round: Int, name: String, text: String, sessionId: String) {
        val line = Line(System.currentTimeMillis(), topic.take(60), round, name.take(40), text, sessionId)
        val next = (listOf(line) + loadHistory(context)).take(MAX_HISTORY)
        val arr = org.json.JSONArray()
        next.forEach {
            arr.put(
                org.json.JSONObject()
                    .put("t", it.at).put("q", it.topic).put("r", it.round)
                    .put("n", it.name).put("x", it.text).put("s", it.sessionId),
            )
        }
        runCatching { prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply() }
    }

    fun clearHistory(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_HISTORY).apply() }
    }
}
