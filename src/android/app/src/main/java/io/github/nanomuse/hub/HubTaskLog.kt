package io.github.nanomuse.hub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / hub persistent tasks] A small persistent record of the tasks
 * other devices asked this phone to run: who, which session, when, and how it
 * ended. Survives restarts (SharedPreferences `doro_hub_tasks`), at most
 * [MAX] entries. It is a log only — it does not resume or re-run anything.
 */
object HubTaskLog {

    const val MAX = 30
    private const val PREFS = "doro_hub_tasks"
    private const val KEY = "tasks_json"

    data class Record(
        val callId: String,
        val sender: String,
        val conversation: String,
        val sessionId: String,
        val startedAt: Long,
        val status: String,
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun clean(s: String, max: Int): String =
        s.replace('\n', ' ').replace('\r', ' ').trim().take(max)

    fun load(context: Context): List<Record> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Record>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Record(
                    callId = o.optString("call"),
                    sender = o.optString("sender"),
                    conversation = o.optString("conversation"),
                    sessionId = o.optString("session"),
                    startedAt = o.optLong("at", 0L),
                    status = o.optString("status"),
                ),
            )
        }
        return out.takeLast(MAX)
    }

    private fun save(context: Context, list: List<Record>) {
        val arr = JSONArray()
        for (r in list.takeLast(MAX)) {
            arr.put(
                JSONObject()
                    .put("call", r.callId).put("sender", r.sender).put("conversation", r.conversation)
                    .put("session", r.sessionId).put("at", r.startedAt).put("status", r.status),
            )
        }
        runCatching { prefs(context).edit().putString(KEY, arr.toString()).apply() }
    }

    @Synchronized
    fun start(context: Context, callId: String, sender: String, conversation: String, sessionId: String) {
        val cur = load(context).filter { it.callId != callId }.toMutableList()
        cur.add(
            Record(
                callId = callId,
                sender = clean(sender, 60),
                conversation = clean(conversation, 80),
                sessionId = sessionId,
                startedAt = System.currentTimeMillis(),
                status = "running",
            ),
        )
        save(context, cur)
    }

    @Synchronized
    fun finish(context: Context, callId: String, status: String) {
        val cur = load(context).map {
            if (it.callId == callId) it.copy(status = clean(status, 24)) else it
        }
        save(context, cur)
    }

    fun clear(context: Context) {
        runCatching { prefs(context).edit().remove(KEY).apply() }
    }
}
