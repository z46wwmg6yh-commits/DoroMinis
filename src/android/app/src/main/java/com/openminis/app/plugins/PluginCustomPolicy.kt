package com.openminis.app.plugins

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra plugin market — dev kit slice]
 * User-authored plugin catalogue entries. Pure JVM (no Android APIs) so it can
 * be unit-tested; storage lives in [PluginCustomStore].
 *
 * An entry is metadata only — nothing here installs or runs a plugin.
 */
object PluginCustomPolicy {

    const val MAX_ENTRIES = 50
    const val MAX_NAME = 60
    const val MAX_SUMMARY = 300
    const val MAX_CATEGORY = 30
    const val MAX_TRANSPORT = 30
    private const val FORMAT_VERSION = 1

    data class Entry(
        val id: String,
        val name: String,
        val category: String,
        val transport: String,
        val summary: String,
        val requiresNetwork: Boolean,
    )

    data class Draft(
        val name: String,
        val category: String = "",
        val transport: String = "",
        val summary: String = "",
        val requiresNetwork: Boolean = false,
    )

    /** Normalises text fields; null when the draft is unusable. */
    fun cleanDraft(draft: Draft): Draft? {
        val name = draft.name.trim()
        if (name.isEmpty() || name.length > MAX_NAME) return null
        val summary = draft.summary.trim()
        if (summary.length > MAX_SUMMARY) return null
        val category = draft.category.trim().ifEmpty { "自定义" }.take(MAX_CATEGORY)
        val transport = draft.transport.trim().ifEmpty { "MCP" }.take(MAX_TRANSPORT)
        return Draft(name, category, transport, summary, draft.requiresNetwork)
    }

    fun add(list: List<Entry>, draft: Draft, id: String, now: Long): List<Entry>? {
        val clean = cleanDraft(draft) ?: return null
        if (list.size >= MAX_ENTRIES) return null
        // Same name replaces the old entry instead of duplicating.
        val next = list.filter { it.name != clean.name }.toMutableList()
        next.add(0, Entry(id, clean.name, clean.category, clean.transport, clean.summary, clean.requiresNetwork))
        return next.take(MAX_ENTRIES)
    }

    fun remove(list: List<Entry>, id: String): List<Entry> = list.filter { it.id != id }

    fun toCatalogEntries(list: List<Entry>): List<PluginCatalog.Entry> = list.map {
        PluginCatalog.Entry(it.id, it.name, it.category, it.transport, it.summary, it.requiresNetwork)
    }

    fun encode(list: List<Entry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("category", e.category)
                    .put("transport", e.transport)
                    .put("summary", e.summary)
                    .put("requiresNetwork", e.requiresNetwork),
            )
        }
        return JSONObject().put("v", FORMAT_VERSION).put("entries", arr).toString()
    }

    /** Fail-closed: unknown version or bad JSON -> empty list. Drops invalid rows. */
    fun decode(raw: String?): List<Entry> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (root.optInt("v", -1) != FORMAT_VERSION) return emptyList()
        val arr = root.optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty() || name.length > MAX_NAME) continue
            out.add(
                Entry(
                    id = id,
                    name = name,
                    category = o.optString("category").trim().take(MAX_CATEGORY),
                    transport = o.optString("transport").trim().take(MAX_TRANSPORT),
                    summary = o.optString("summary").trim().take(MAX_SUMMARY),
                    requiresNetwork = o.optBoolean("requiresNetwork", false),
                ),
            )
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }
}
