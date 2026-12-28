package com.openminis.app.routine

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Routines] Pure policy for local "routines": named prompt
 * templates the user keeps around (a recurring task's wording), stored on the
 * device. A routine is just text — nothing schedules or sends it.
 *
 * Pure JVM so every rule is unit-testable.
 */
object RoutinePolicy {

    const val FORMAT_VERSION = 1
    const val MAX_ROUTINES = 30
    const val MAX_NAME = 60
    const val MAX_PROMPT = 4000

    data class Routine(val id: String, val name: String, val prompt: String, val createdAt: Long)

    private fun oneLine(raw: String, max: Int): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(max)

    fun cleanName(raw: String?): String = oneLine(raw.orEmpty(), MAX_NAME).ifEmpty { "例行事务" }

    fun cleanPrompt(raw: String?): String = raw.orEmpty().trim().take(MAX_PROMPT)

    fun newId(now: Long): String = "rt_" + now.toString(36)

    fun sanitize(list: List<Routine>?): List<Routine> {
        if (list == null) return emptyList()
        val out = ArrayList<Routine>()
        val seen = HashSet<String>()
        for (r in list) {
            val name = cleanName(r.name)
            val prompt = cleanPrompt(r.prompt)
            if (prompt.isEmpty()) continue
            val id = r.id.trim().take(64).ifEmpty { newId(r.createdAt) }
            if (!seen.add(id)) continue
            out.add(Routine(id, name, prompt, r.createdAt.coerceAtLeast(0L)))
            if (out.size >= MAX_ROUTINES) break
        }
        return out
    }

    /** Add a new routine; null when the prompt is blank. */
    fun add(list: List<Routine>, name: String, prompt: String, now: Long = System.currentTimeMillis()): List<Routine>? {
        val p = cleanPrompt(prompt)
        if (p.isEmpty()) return null
        val cur = sanitize(list).toMutableList()
        cur.add(Routine(newId(now) + "_" + (cur.size + 1), cleanName(name), p, now))
        while (cur.size > MAX_ROUTINES) cur.removeAt(0)
        return cur
    }

    fun remove(list: List<Routine>, id: String): List<Routine> = sanitize(list).filter { it.id != id }

    fun encode(list: List<Routine>): String {
        val arr = JSONArray()
        for (r in sanitize(list)) {
            arr.put(JSONObject().put("id", r.id).put("name", r.name).put("prompt", r.prompt).put("at", r.createdAt))
        }
        return JSONObject().put("v", FORMAT_VERSION).put("routines", arr).toString()
    }

    /** Unknown version / malformed JSON → empty list (fail closed). */
    fun decode(raw: String?): List<Routine> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("routines") ?: return emptyList()
        val out = ArrayList<Routine>()
        for (i in 0 until arr.length()) {
            val ro = arr.optJSONObject(i) ?: continue
            out.add(Routine(ro.optString("id"), ro.optString("name"), ro.optString("prompt"), ro.optLong("at", 0L)))
        }
        return sanitize(out)
    }
}
