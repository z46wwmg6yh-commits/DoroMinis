package com.openminis.app.persona

import org.json.JSONObject

/**
 * [Doro fusion / Ultra per-session persona override] Pure policy + codec for a
 * per-session persona / instructions text.
 *
 * The override is local text keyed by session id. When a session has one, the
 * system prompt gets an extra "session persona" block right after the global
 * identity/personality section, telling the model that for this session this
 * text wins over the general persona when the two conflict. It never touches
 * SOUL.md itself and never leaves the device except as part of the normal
 * system prompt sent to the model the user chose.
 *
 * Pure JVM (org.json only) so every rule is unit-testable; no I/O here.
 */
object SessionPersonaPolicy {

    const val FORMAT_VERSION = 1
    const val MAX_SESSIONS = 30
    const val MAX_CHARS = 1000

    fun clean(raw: String?): String = raw.orEmpty().trim().take(MAX_CHARS)

    /** Drop blank / oversized-key entries and cap the number of sessions. */
    fun sanitize(map: Map<String, String>?): Map<String, String> {
        if (map == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in map) {
            val id = k.trim().take(96)
            val text = clean(v)
            if (id.isEmpty() || text.isEmpty()) continue
            out[id] = text
            if (out.size >= MAX_SESSIONS) break
        }
        return out
    }

    /** Set (or with a blank text, remove) one session's override. */
    fun set(map: Map<String, String>, sessionId: String, text: String): Map<String, String> {
        val id = sessionId.trim()
        if (id.isEmpty()) return map
        val next = LinkedHashMap(map)
        val cleanText = clean(text)
        if (cleanText.isEmpty()) {
            next.remove(id)
            return next
        }
        next.remove(id)
        next[id] = cleanText
        return sanitize(next)
    }

    fun get(map: Map<String, String>, sessionId: String?): String? =
        sessionId?.trim()?.let { map[it] }?.takeIf { it.isNotEmpty() }

    fun encode(map: Map<String, String>): String {
        val o = JSONObject()
        for ((k, v) in sanitize(map)) o.put(k, v)
        return JSONObject().put("v", FORMAT_VERSION).put("overrides", o).toString()
    }

    /** Unknown version / bad shape → empty map (fail closed, nothing injected). */
    fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyMap()
        val map = o.optJSONObject("overrides") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val it = map.keys()
        while (it.hasNext()) {
            val k = it.next()
            out[k] = map.optString(k, "")
        }
        return sanitize(out)
    }

    /** The system-prompt block for an override text, or null when blank. */
    fun fragment(text: String?): String? {
        val t = clean(text)
        if (t.isEmpty()) return null
        return "# 本次会话的人格覆盖（仅本会话；与上面的性格/口吻设定冲突时，以这里为准）\n" + t
    }
}
