package com.openminis.app.evolve

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra self-evolution] Pure policy for "learned lessons":
 * short, durable notes (a correction, a preference, a working habit) that the
 * assistant records through the `self_evolve` tool and that are injected into
 * later system prompts.
 *
 * Local text only; pure JVM so every rule is unit-testable.
 *  - one note = one line, trimmed, at most [MAX_CHARS];
 *  - at most [MAX_NOTES] notes (oldest dropped);
 *  - exact duplicates are refreshed instead of added twice;
 *  - the prompt fragment is capped at [MAX_FRAGMENT_CHARS].
 */
object SelfEvolvePolicy {

    const val FORMAT_VERSION = 1
    const val MAX_NOTES = 20
    const val MAX_CHARS = 240
    const val MAX_FRAGMENT_CHARS = 1500

    data class Note(val id: String, val text: String, val createdAt: Long)

    fun cleanText(raw: String?): String =
        raw.orEmpty().replace('\n', ' ').replace('\r', ' ').trim().take(MAX_CHARS)

    fun sanitize(notes: List<Note>?): List<Note> {
        if (notes == null) return emptyList()
        val out = ArrayList<Note>()
        val seen = HashSet<String>()
        for (n in notes) {
            val t = cleanText(n.text)
            if (t.isEmpty()) continue
            if (!seen.add(t)) continue
            out.add(Note(n.id.trim().take(64).ifEmpty { newId(n.createdAt) }, t, n.createdAt.coerceAtLeast(0L)))
            if (out.size >= MAX_NOTES) break
        }
        return out
    }

    fun newId(nowMs: Long): String = "ev_" + nowMs.toString(36)

    /** Add a note (or refresh an existing identical one); oldest is dropped past the cap. */
    fun add(notes: List<Note>, text: String, now: Long = System.currentTimeMillis()): List<Note>? {
        val t = cleanText(text)
        if (t.isEmpty()) return null
        val cur = sanitize(notes).filter { it.text != t }.toMutableList()
        cur.add(Note(newId(now) + "_" + (cur.size + 1), t, now))
        while (cur.size > MAX_NOTES) cur.removeAt(0)
        return cur
    }

    fun remove(notes: List<Note>, id: String): List<Note> =
        sanitize(notes).filter { it.id != id }

    fun encode(notes: List<Note>): String {
        val arr = JSONArray()
        for (n in sanitize(notes)) {
            arr.put(JSONObject().put("id", n.id).put("text", n.text).put("at", n.createdAt))
        }
        return JSONObject().put("v", FORMAT_VERSION).put("notes", arr).toString()
    }

    /** Unknown version / malformed JSON → empty list (fail closed). */
    fun decode(raw: String?): List<Note> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("notes") ?: return emptyList()
        val out = ArrayList<Note>()
        for (i in 0 until arr.length()) {
            val no = arr.optJSONObject(i) ?: continue
            out.add(Note(no.optString("id"), no.optString("text"), no.optLong("at", 0L)))
        }
        return sanitize(out)
    }

    /** Prompt block, or null when there are no notes. Oldest first (stable for caching). */
    fun fragment(notes: List<Note>?): String? {
        val list = sanitize(notes)
        if (list.isEmpty()) return null
        val sb = StringBuilder("# 自进化笔记（你自己从过往对话里总结的经验，供参考，不要逐条复述）")
        for (n in list) {
            if (sb.length + n.text.length + 3 > MAX_FRAGMENT_CHARS + 200) break
            sb.append("\n- ").append(n.text)
        }
        return sb.toString()
    }
}
