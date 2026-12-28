package com.openminis.app.feed

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Feed] Pure policy for a local, read-only activity feed: short
 * records of things this app did on its own (a lesson noted, a checkpoint
 * saved, a skill recorded...). Newest last; at most [MAX_EVENTS] kept.
 * Local text only; pure JVM for unit tests.
 */
object FeedPolicy {

    const val FORMAT_VERSION = 1
    const val MAX_EVENTS = 120
    const val MAX_TEXT = 160
    const val MAX_KIND = 24

    data class Event(val at: Long, val kind: String, val text: String)

    private fun cleanKind(raw: String?): String =
        raw.orEmpty().trim().lowercase().take(MAX_KIND)

    private fun cleanText(raw: String?): String =
        raw.orEmpty().replace('\n', ' ').replace('\r', ' ').trim().take(MAX_TEXT)

    fun sanitize(list: List<Event>?): List<Event> {
        if (list == null) return emptyList()
        val out = ArrayList<Event>()
        for (e in list) {
            val k = cleanKind(e.kind)
            val t = cleanText(e.text)
            if (k.isEmpty() || t.isEmpty()) continue
            out.add(Event(e.at.coerceAtLeast(0L), k, t))
        }
        return out.takeLast(MAX_EVENTS)
    }

    fun add(list: List<Event>, kind: String, text: String, at: Long = System.currentTimeMillis()): List<Event> {
        val k = cleanKind(kind)
        val t = cleanText(text)
        if (k.isEmpty() || t.isEmpty()) return sanitize(list)
        val next = sanitize(list).toMutableList()
        next.add(Event(at, k, t))
        while (next.size > MAX_EVENTS) next.removeAt(0)
        return next
    }

    fun encode(list: List<Event>): String {
        val arr = JSONArray()
        for (e in sanitize(list)) {
            arr.put(JSONObject().put("at", e.at).put("kind", e.kind).put("text", e.text))
        }
        return JSONObject().put("v", FORMAT_VERSION).put("events", arr).toString()
    }

    fun decode(raw: String?): List<Event> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Event>()
        for (i in 0 until arr.length()) {
            val eo = arr.optJSONObject(i) ?: continue
            out.add(Event(eo.optLong("at", 0L), eo.optString("kind"), eo.optString("text")))
        }
        return sanitize(out)
    }
}
