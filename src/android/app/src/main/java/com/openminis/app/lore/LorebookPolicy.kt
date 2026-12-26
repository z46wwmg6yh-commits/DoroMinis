package com.openminis.app.lore

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra world book] Pure policy for a local "world book"
 * (lorebook): keyword-triggered setting entries that are appended to the
 * system prompt when the user's message mentions one of their keywords.
 *
 * Pure JVM (org.json only) so every rule is unit-testable. No I/O here.
 * Rules that matter:
 *  - an entry needs content, and either at least one valid keyword or the
 *    `constant` flag (always injected);
 *  - keywords are trimmed, lowercased for matching unless `caseSensitive`,
 *    deduplicated, capped;
 *  - at most [MAX_HITS] entries are injected and their total length is capped
 *    at [MAX_PROMPT_CHARS], so a lorebook can never blow up the prompt;
 *  - inject order = entry order (stable), which keeps the prompt prefix
 *    byte-stable for caching when the same hits recur.
 */
object LorebookPolicy {

    const val FORMAT_VERSION = 1
    const val MAX_ENTRIES = 60
    const val MAX_KEYS = 12
    const val MAX_KEY_CHARS = 40
    const val MAX_NAME_CHARS = 60
    const val MAX_CONTENT_CHARS = 1200
    const val MAX_SCAN_CHARS = 6000
    const val MAX_HITS = 8
    const val MAX_PROMPT_CHARS = 4000

    data class Entry(
        val id: String,
        val name: String,
        val keys: List<String> = emptyList(),
        val content: String = "",
        val enabled: Boolean = true,
        val constant: Boolean = false,
        val caseSensitive: Boolean = false,
    )

    data class Hit(val entry: Entry, val matchedKey: String?)

    private fun cleanLine(raw: String, max: Int): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(max)

    fun cleanName(raw: String): String = cleanLine(raw, MAX_NAME_CHARS).ifEmpty { "未命名条目" }

    /** Split a raw keyword field on commas (Chinese / ASCII), newlines and semicolons. */
    fun parseKeys(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        for (part in raw.split(',', '，', '\n', '\r', ';', '；', '、')) {
            val k = cleanLine(part, MAX_KEY_CHARS)
            if (k.isNotEmpty()) out.add(k)
            if (out.size >= MAX_KEYS) break
        }
        return out.toList()
    }

    fun sanitizeEntry(e: Entry?): Entry? {
        if (e == null) return null
        val content = e.content.trim().take(MAX_CONTENT_CHARS)
        if (content.isEmpty()) return null
        val keys = e.keys.map { cleanLine(it, MAX_KEY_CHARS) }.filter { it.isNotEmpty() }
            .distinctBy { normalizeKey(it, e.caseSensitive) }.take(MAX_KEYS)
        if (keys.isEmpty() && !e.constant) return null
        val id = e.id.trim().take(64).ifEmpty { "lb_" + (e.name + content).hashCode().toUInt().toString(36) }
        return Entry(
            id = id,
            name = cleanName(e.name),
            keys = keys,
            content = content,
            enabled = e.enabled,
            constant = e.constant,
            caseSensitive = e.caseSensitive,
        )
    }

    fun sanitize(entries: List<Entry>?): List<Entry> {
        if (entries == null) return emptyList()
        val out = ArrayList<Entry>()
        val seen = HashSet<String>()
        for (e in entries) {
            val c = sanitizeEntry(e) ?: continue
            if (!seen.add(c.id)) continue
            out.add(c)
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }

    private fun normalizeKey(raw: String, caseSensitive: Boolean): String =
        if (caseSensitive) raw.trim() else raw.trim().lowercase()

    private fun encodeEntry(e: Entry): JSONObject = JSONObject()
        .put("id", e.id)
        .put("name", e.name)
        .put("keys", JSONArray(e.keys))
        .put("content", e.content)
        .put("enabled", e.enabled)
        .put("constant", e.constant)
        .put("case", e.caseSensitive)

    private fun decodeEntry(o: JSONObject): Entry? {
        val arr = o.optJSONArray("keys") ?: JSONArray()
        val keys = (0 until arr.length()).map { arr.optString(it) }
        return sanitizeEntry(
            Entry(
                id = o.optString("id"),
                name = o.optString("name"),
                keys = keys,
                content = o.optString("content"),
                enabled = o.optBoolean("enabled", true),
                constant = o.optBoolean("constant", false),
                caseSensitive = o.optBoolean("case", false),
            ),
        )
    }

    fun encode(entries: List<Entry>): String {
        val arr = JSONArray()
        for (e in sanitize(entries)) arr.put(encodeEntry(e))
        return JSONObject().put("v", FORMAT_VERSION).put("entries", arr).toString()
    }

    /** Unknown version / malformed JSON → empty list (fail closed, no repair). */
    fun decode(raw: String?): List<Entry> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("entries") ?: return emptyList()
        val list = ArrayList<Entry>()
        for (i in 0 until arr.length()) {
            val eo = arr.optJSONObject(i) ?: continue
            decodeEntry(eo)?.let { list.add(it) }
        }
        return sanitize(list)
    }

    /**
     * Entries that should be injected for [text]: `constant` entries always,
     * others when one of their keywords is a substring of the (lowercased)
     * text. Scan is limited to the first [MAX_SCAN_CHARS] characters.
     * Deterministic; stops at [maxHits] entries or [budgetChars] of content.
     */
    fun select(
        entries: List<Entry>?,
        text: String?,
        maxHits: Int = MAX_HITS,
        budgetChars: Int = MAX_PROMPT_CHARS,
    ): List<Hit> {
        val list = sanitize(entries)
        val raw = text.orEmpty().take(MAX_SCAN_CHARS)
        if (raw.isEmpty()) return emptyList()
        val lowered = raw.lowercase()
        val out = ArrayList<Hit>()
        var used = 0
        for (e in list) {
            if (!e.enabled) continue
            if (out.size >= maxHits) break
            var matched: String? = null
            if (e.constant) {
                matched = null
            } else {
                for (k in e.keys) {
                    val needle = normalizeKey(k, e.caseSensitive)
                    val hay = if (e.caseSensitive) raw else lowered
                    if (needle.isNotEmpty() && hay.contains(needle)) {
                        matched = k
                        break
                    }
                }
                if (matched == null) continue
            }
            if (used + e.content.length > budgetChars) continue
            used += e.content.length
            out.add(Hit(e, matched))
        }
        return out
    }

    /** Render hits into a prompt block, or null when there are none. */
    fun promptFragment(hits: List<Hit>?): String? {
        if (hits.isNullOrEmpty()) return null
        val sb = StringBuilder("# 世界书（与本次对话相关的设定，只作背景参考）")
        for (h in hits) {
            sb.append("\n## ").append(h.entry.name)
            sb.append("\n").append(h.entry.content)
        }
        return sb.toString().take(MAX_PROMPT_CHARS + 400)
    }

    fun fragmentFor(entries: List<Entry>?, text: String?): String? =
        promptFragment(select(entries, text))
}
