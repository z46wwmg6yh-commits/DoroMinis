package com.openminis.app.memory

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * [P3/project-memory] Per-workspace project memory, kept deliberately separate
 * from both the session summary (in-conversation evidence) and the advanced
 * long-term store (cross-session records).
 *
 * Files read from the CURRENT session's workspace only:
 *   - AGENTS.md
 *   - .operit/coding-memory.md  (shared with Operit2's coding workspace)
 *
 * Off by default; the user turns it on in Settings → Memory. Total injected
 * text is capped at [MAX_CHARS] so the three memory layers cannot blow up the
 * context budget together.
 */
object ProjectMemoryPrefs {
    private const val PREFS = "minis_memory_prefs"
    private const val KEY_ENABLED = "memory.project.enabled"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}

object ProjectAgentsMemory {
    const val MAX_CHARS = 4000

    private val FILES = listOf(
        "AGENTS.md" to "AGENTS.md",
        ".operit/coding-memory.md" to ".operit/coding-memory.md",
    )

    /**
     * Returns the prompt fragment for [sessionId]'s workspace, or null when
     * disabled, the session is unknown, or no project memory file exists.
     * Never throws: an unreadable file simply contributes nothing.
     */
    fun fragmentFor(context: Context, sessionId: String?): String? {
        if (!ProjectMemoryPrefs.isEnabled(context)) return null
        if (sessionId.isNullOrBlank()) return null
        // Session ids are UUID-ish; refuse anything that could escape the
        // minis-sessions directory.
        if (sessionId.contains('/') || sessionId.contains('\\') || sessionId.contains("..")) return null
        val workspace = File(context.filesDir, "minis-sessions/$sessionId/workspace")
        if (!workspace.isDirectory) return null

        val body = StringBuilder()
        var remaining = MAX_CHARS
        for ((rel, label) in FILES) {
            if (remaining <= 0) break
            val f = File(workspace, rel)
            if (!f.isFile) continue
            val text = runCatching { f.readText() }.getOrNull()?.trim().orEmpty()
            if (text.isEmpty()) continue
            val head = "\n\n[project $label]\n"
            val room = remaining - head.length
            if (room <= 0) break
            val chunk = if (text.length > room) text.take(room) else text
            body.append(head).append(chunk)
            remaining -= head.length + chunk.length
        }
        if (body.isEmpty()) return null
        return "\n\nProject memory (AGENTS.md, user-enabled project conventions):" + body.toString()
    }
}
