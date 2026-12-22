package com.openminis.app.tools

import org.json.JSONObject
import java.security.MessageDigest

/** Only the two experimental UI tools use this gate. No raw arguments retained. */
internal object UiSafetyExecution {
    private data class Entry(val guard: UiSafetyGuard, var touched: Long, var active: Int = 0)
    private val sessions = mutableMapOf<String, Entry>()

    fun run(tool: String, sessionId: String?, args: String, execute: () -> ToolExecutionResult): ToolExecutionResult {
        val now = System.nanoTime() / 1_000_000
        val entry = synchronized(sessions) {
            sessions.entries.removeAll { it.value.active == 0 && now - it.value.touched >= 60_000 }
            val key = sessionId ?: "ui-tools-default"
            if (key !in sessions && sessions.size >= 256) return ToolExecutionResult(
                "UI safety: session capacity reached; retry after 60000 ms.", false,
            )
            sessions.getOrPut(key) { Entry(UiSafetyGuard(), now) }.also { it.touched = now; it.active++ }
        }
        // Titles are display-only and must not allow a repeated action to evade the limit.
        val canonical = runCatching {
            val obj = JSONObject(args)
            obj.keys().asSequence().filter { it != "tool_title" }.sorted()
                .joinToString("\n") { "$it=${obj.get(it)}" }
        }.getOrDefault("invalid-json")
        val signature = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
            .joinToString("") { "%02x".format(it) }
        try {
            entry.guard.begin(tool, signature)?.let { return ToolExecutionResult(it, false) }
            var success = false
            try {
                return execute().also { success = it.success }
            } finally {
                entry.guard.complete(tool, success)
            }
        } finally {
            synchronized(sessions) { entry.active--; entry.touched = System.nanoTime() / 1_000_000 }
        }
    }
}
