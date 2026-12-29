package com.openminis.app.account

import java.io.File

/**
 * [Doro fusion / nanoMuse cloud account — data inventory] Read-only view of
 * the files under `filesDir` that belong to the account (memory, feed, goals,
 * avatar, shared workspace — [AccountScope.accountPaths]), plus the plan for
 * putting them aside under `accounts/<account dir>/<rel>` when the signed-in
 * account changes.
 *
 * Nothing here moves, copies or deletes anything: the plan is data the UI can
 * show and a later step can execute.
 */
object AccountPathsPolicy {

    data class Entry(
        val rel: String,
        val exists: Boolean,
        val isDir: Boolean,
        val bytes: Long,
    )

    /** Walk [root] without following links out of it; returns total bytes or 0. */
    private fun sizeOf(f: File): Long {
        if (f.isFile) return f.length()
        if (!f.isDirectory) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(f)
        var guard = 0
        while (stack.isNotEmpty() && guard++ < 20_000) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (c in children) {
                if (c.isDirectory) stack.addLast(c) else if (c.isFile) total += c.length()
            }
        }
        return total
    }

    /** What exists of [paths] under [filesDir]; one row per declared path. */
    fun inventory(filesDir: File, paths: List<String> = AccountScope.accountPaths): List<Entry> =
        paths.map { rel ->
            val f = File(filesDir, rel)
            Entry(rel = rel, exists = f.exists(), isDir = f.isDirectory, bytes = if (f.exists()) sizeOf(f) else 0L)
        }

    /** Relative target when the account's data is put aside. */
    fun putAsideRel(accountKey: String, rel: String): String =
        "accounts/${AccountScope.dirName(accountKey)}/$rel"

    /**
     * Moves that would put the current account's existing paths aside:
     * `from` and `to` are relative to filesDir. A path that does not exist is
     * not in the plan; a target that already exists is skipped (never
     * overwrite what is already put aside).
     */
    fun putAsidePlan(
        filesDir: File,
        accountKey: String,
        paths: List<String> = AccountScope.accountPaths,
    ): List<Pair<String, String>> {
        if (accountKey == AccountScope.LOCAL) return emptyList() // local data is never put aside
        val out = ArrayList<Pair<String, String>>()
        for (rel in paths) {
            val from = File(filesDir, rel)
            if (!from.exists()) continue
            val toRel = putAsideRel(accountKey, rel)
            if (File(filesDir, toRel).exists()) continue
            out.add(rel to toRel)
        }
        return out
    }

    /** Human label for a byte count (1023 B, 12 KB, 3.4 MB). */
    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${(bytes + 512) / 1024} KB"
        else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
