package com.openminis.app.artifacts

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [Doro fusion / Rikka artifacts center] PURE policy for the read-only
 * snapshot slice — no Android, no I/O, JVM-testable.
 *
 * Scope is deliberately narrow: a user-picked project root or session
 * workspace is walked with hard limits and turned into an in-memory immutable
 * snapshot (relative path, size, mtime, SHA-256 digest). There is no write,
 * delete, rollback, version store, database table or blob store in this
 * slice, and a listed file is just a file that exists now — the UI must not
 * present old files as results produced by a conversation.
 */
object ArtifactSnapshotPolicy {

    /** Recursion limit from the selected root. */
    const val MAX_DEPTH = 6

    /** Hard cap on listed file entries; the UI says when it was hit. */
    const val MAX_ENTRIES = 300

    /** Directories larger than this are not fully enumerated (bounded scan). */
    const val MAX_CHILDREN_PER_DIR = 600

    /** SHA-256 is computed over at most this many leading bytes per file. */
    const val MAX_HASH_BYTES = 512 * 1024

    /** Total bytes read for hashing per snapshot; later files get no digest. */
    const val MAX_TOTAL_HASH_BYTES = 16 * 1024 * 1024

    /** Internal trees never listed as user artifacts. */
    private val SKIPPED_DIR_NAMES = setOf(".git", ".traces", "node_modules", "__pycache__")

    data class Entry(
        val relativePath: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val sha256: String,
        /** False when the file is larger than [MAX_HASH_BYTES] and only a prefix was hashed. */
        val hashComplete: Boolean,
    )

    data class Snapshot(
        val rootLabel: String,
        val rootKind: ArtifactRootKind,
        val generatedAt: Long,
        val entries: List<Entry>,
        val truncated: Boolean,
        val skippedDirectories: Int,
        val skippedOversizeDirs: Int,
        val skippedSymlinks: Int,
        val hashBudgetExhausted: Boolean,
        val totalBytes: Long,
        val snapshotDigest: String,
    )

    fun skippedDirectory(name: String): Boolean = name in SKIPPED_DIR_NAMES

    /** Relative path (already normalized by ArtifactPathPolicy) must fit the root kind. */
    fun isAllowedRelative(kind: ArtifactRootKind, relative: String): Boolean =
        ArtifactPathPolicy.matchesRootKind(kind, relative)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    /** Stable digest of the whole snapshot: sorted by path, independent of listing order. */
    fun snapshotDigest(entries: List<Entry>): String {
        val sb = StringBuilder()
        entries.sortedBy { it.relativePath }.forEach { e ->
            sb.append(e.relativePath).append('\n')
            sb.append(e.sizeBytes).append('\n')
            sb.append(e.sha256).append('\n')
        }
        return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** Deterministic path order used for display and digest. */
    fun orderEntries(entries: List<Entry>): List<Entry> = entries.sortedBy { it.relativePath }

    /** Newest-first view for the UI (does not change the snapshot digest input). */
    fun byNewest(entries: List<Entry>): List<Entry> =
        entries.sortedWith(compareByDescending<Entry> { it.lastModifiedMs }.thenBy { it.relativePath })

    fun shortDigest(hex: String, chars: Int = 12): String =
        if (hex.length <= chars) hex else hex.take(chars)

    fun formatBytes(bytes: Long): String = when {
        bytes < 0 -> "?"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun formatTimestamp(epochMillis: Long): String {
        if (epochMillis <= 0L) return "?"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fmt.timeZone = TimeZone.getDefault()
        return fmt.format(Date(epochMillis))
    }

    /** True when the tree has more children than the bounded scan should enumerate. */
    fun exceedsDirectoryBudget(childCount: Int): Boolean = childCount > MAX_CHILDREN_PER_DIR

    /** True when another entry would exceed [MAX_ENTRIES]. */
    fun reachedEntryCap(currentCount: Int): Boolean = currentCount >= MAX_ENTRIES
}
