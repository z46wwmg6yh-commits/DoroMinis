package com.openminis.app.memory

import org.json.JSONObject
import java.util.Locale

/**
 * [P3/advanced-memory] Presentation-only helpers for the structured memory
 * tools. The advanced store returns small JSON documents; the legacy Markdown
 * tools returned plain text, so the tool cards/detail sheet/previews must
 * unwrap these to stay readable. Never throws: any unexpected shape falls back
 * to the raw text.
 */
object AdvancedMemoryUiText {
    val toolNames: Set<String> = setOf("memory_write", "memory_update", "memory_delete", "memory_get")

    fun prettyToolResult(toolName: String, raw: String): String {
        if (toolName !in toolNames || raw.isBlank()) return raw
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        return when (toolName) {
            "memory_get" -> prettySearch(obj) ?: raw
            else -> prettyMutation(obj) ?: raw
        }
    }

    private fun prettySearch(obj: JSONObject): String? {
        val arr = obj.optJSONArray("memories") ?: return null
        if (arr.length() == 0) return "没有找到相关记忆"
        return buildString {
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (i > 0) append("\n")
                val kind = m.optString("kind", "").lowercase(Locale.ROOT)
                val content = m.optString("content", "").trim()
                val score = m.optDouble("score", 0.0)
                append("· ")
                if (kind.isNotEmpty()) append("[").append(kind).append("] ")
                append(content)
                if (score > 0.0) append(String.format(Locale.ROOT, "  (相关度 %.2f)", score))
            }
        }
    }

    private fun prettyMutation(obj: JSONObject): String? {
        if (!obj.has("ok")) return null
        if (!obj.optBoolean("ok", false)) return null
        val id = obj.optString("id", "")
        return when {
            obj.optBoolean("deleted", false) -> if (id.isNotBlank()) "已删除记忆 $id" else "已删除记忆"
            id.isNotBlank() -> "已保存记忆 $id"
            else -> "已保存记忆"
        }
    }

    /** Short one-line preview for session list / tool rows. */
    fun preview(toolName: String, argsJson: String, resultText: String): String {
        if (toolName !in toolNames) return resultText
        val args = runCatching { JSONObject(argsJson) }.getOrNull()
        return when (toolName) {
            "memory_write", "memory_update" -> {
                val c = args?.optString("content", "").orEmpty().trim()
                if (c.isNotEmpty()) {
                    c.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: ""
                } else {
                    prettyToolResult(toolName, resultText)
                }
            }
            "memory_delete" -> {
                val id = args?.optString("id", "").orEmpty().trim()
                if (id.isNotBlank()) "删除记忆 $id" else resultText
            }
            else -> {
                val kw = args?.optString("keywords", "").orEmpty().trim()
                if (kw.isNotEmpty()) "搜索记忆：$kw" else "列出最近记忆"
            }
        }
    }
}
