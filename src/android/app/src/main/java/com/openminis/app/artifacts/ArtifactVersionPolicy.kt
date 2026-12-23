package com.openminis.app.artifacts

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [Doro fusion / Rikka artifacts center — local version compare slice] PURE
 * policy: no Android, no file I/O, JVM-testable.
 *
 * This is an increment on top of the read-only snapshot from the previous
 * slice. It adds:
 *  - a compact JSON encoding of one snapshot so it can be kept as a LOCAL
 *    version record under the app private directory (metadata only — the
 *    user's project/workspace files are never written, moved or deleted);
 *  - a pure comparison between two snapshots (added / removed / modified /
 *    unchanged / unknown);
 *  - a plain-text rendering of that comparison for on-screen display and for
 *    a local export file.
 *
 * What it deliberately does NOT do: no rollback, no restore, no blob store,
 * no database table, no automatic scheduling, no upload. A "version" here is
 * just a recorded list of path+size+mtime+digest from a snapshot the user
 * already took; it can prove that files differ, it cannot bring them back.
 */
object ArtifactVersionPolicy {

    /** Encoding format tag; a record written by a future format is ignored, not guessed. */
    const val FORMAT_VERSION = 1

    /** Oldest version records of one root beyond this count are pruned. */
    const val MAX_VERSIONS_PER_ROOT = 8

    /** A single encoded version record is refused above this many characters. */
    const val MAX_STORED_CHARS = 800_000

    /** Exported comparison text is refused above this many characters. */
    const val MAX_EXPORT_CHARS = 400_000

    const val FILE_PREFIX = "v-"
    const val FILE_SUFFIX = ".json"

    private val VERSION_FILE_REGEX = Regex("^v-\\d{8}-\\d{6}-\\d{3}(-\\d+)?\\.json$")
    private val SAFE_KEY_REGEX = Regex("[^A-Za-z0-9._-]")

    enum class ChangeKind { ADDED, REMOVED, MODIFIED, UNCHANGED, UNKNOWN }

    data class Change(
        val relativePath: String,
        val kind: ChangeKind,
        val before: ArtifactSnapshotPolicy.Entry?,
        val after: ArtifactSnapshotPolicy.Entry?,
    ) {
        val sizeDelta: Long
            get() = (after?.sizeBytes ?: 0L) - (before?.sizeBytes ?: 0L)
    }

    /**
     * Result of comparing a baseline snapshot with a newer one.
     *
     * [partial] is true when either side was truncated, had an exhausted hash
     * budget, or contains entries whose digest was not computed — in that case
     * an [ChangeKind.UNCHANGED] verdict only means "no difference was visible
     * within the bounded scan", not "provably identical".
     */
    data class SnapshotDiff(
        val beforeGeneratedAt: Long,
        val afterGeneratedAt: Long,
        val beforeDigest: String,
        val afterDigest: String,
        val beforeEntryCount: Int,
        val afterEntryCount: Int,
        val changes: List<Change>,
        val partial: Boolean,
        val beforeTruncated: Boolean,
        val afterTruncated: Boolean,
        val beforeHashBudgetExhausted: Boolean,
        val afterHashBudgetExhausted: Boolean,
    ) {
        fun count(kind: ChangeKind): Int = changes.count { it.kind == kind }

        val added: Int get() = count(ChangeKind.ADDED)
        val removed: Int get() = count(ChangeKind.REMOVED)
        val modified: Int get() = count(ChangeKind.MODIFIED)
        val unchanged: Int get() = count(ChangeKind.UNCHANGED)
        val unknown: Int get() = count(ChangeKind.UNKNOWN)

        /** True when the two digests differ or any entry changed in a visible way. */
        val hasChanges: Boolean
            get() = added > 0 || removed > 0 || modified > 0 || unknown > 0 ||
                beforeDigest != afterDigest
    }

    // ---------------------------------------------------------------- encoding

    /** Encode a snapshot into a compact JSON string (metadata only). */
    fun encode(snapshot: ArtifactSnapshotPolicy.Snapshot): String {
        val root = JSONObject()
        root.put("format_version", FORMAT_VERSION)
        root.put("root_label", snapshot.rootLabel)
        root.put("root_kind", snapshot.rootKind.wire)
        root.put("generated_at", snapshot.generatedAt)
        root.put("truncated", snapshot.truncated)
        root.put("skipped_directories", snapshot.skippedDirectories)
        root.put("skipped_oversize_dirs", snapshot.skippedOversizeDirs)
        root.put("skipped_symlinks", snapshot.skippedSymlinks)
        root.put("hash_budget_exhausted", snapshot.hashBudgetExhausted)
        root.put("total_bytes", snapshot.totalBytes)
        val arr = JSONArray()
        snapshot.entries.forEach { e ->
            val o = JSONObject()
            o.put("p", e.relativePath)
            o.put("s", e.sizeBytes)
            o.put("m", e.lastModifiedMs)
            o.put("h", e.sha256)
            o.put("c", e.hashComplete)
            arr.put(o)
        }
        root.put("entries", arr)
        return root.toString()
    }

    /**
     * Decode a stored record. Returns null for anything unreadable, for a
     * different format version, or for entries that fail the path rules of
     * their root kind — a damaged record is dropped rather than repaired.
     * The snapshot digest is recomputed from the entries so a stored digest
     * value is never trusted on its own.
     */
    fun decode(text: String, expectedKind: ArtifactRootKind? = null): ArtifactSnapshotPolicy.Snapshot? {
        if (text.isBlank() || text.length > MAX_STORED_CHARS) return null
        return try {
            val root = JSONObject(text)
            if (root.optInt("format_version", -1) != FORMAT_VERSION) return null
            val kind = ArtifactRootKind.fromWire(root.optString("root_kind"))
            if (expectedKind != null && kind != expectedKind) return null
            val generatedAt = root.optLong("generated_at", -1L)
            if (generatedAt <= 0L) return null
            val arr = root.optJSONArray("entries") ?: JSONArray()
            val entries = ArrayList<ArtifactSnapshotPolicy.Entry>(arr.length())
            for (i in 0 until arr.length()) {
                if (entries.size >= ArtifactSnapshotPolicy.MAX_ENTRIES) break
                val o = arr.optJSONObject(i) ?: continue
                val relative = ArtifactPathPolicy.normalizeRelative(o.optString("p")) ?: continue
                if (!ArtifactSnapshotPolicy.isAllowedRelative(kind, relative)) continue
                val sha = o.optString("h")
                if (sha.isNotEmpty() && sha.length != 64) continue
                entries.add(
                    ArtifactSnapshotPolicy.Entry(
                        relativePath = relative,
                        sizeBytes = o.optLong("s", 0L).coerceAtLeast(0L),
                        lastModifiedMs = o.optLong("m", 0L).coerceAtLeast(0L),
                        sha256 = sha,
                        hashComplete = o.optBoolean("c", false),
                    ),
                )
            }
            val ordered = ArtifactSnapshotPolicy.orderEntries(entries)
            ArtifactSnapshotPolicy.Snapshot(
                rootLabel = root.optString("root_label"),
                rootKind = kind,
                generatedAt = generatedAt,
                entries = ordered,
                truncated = root.optBoolean("truncated", false),
                skippedDirectories = root.optInt("skipped_directories", 0).coerceAtLeast(0),
                skippedOversizeDirs = root.optInt("skipped_oversize_dirs", 0).coerceAtLeast(0),
                skippedSymlinks = root.optInt("skipped_symlinks", 0).coerceAtLeast(0),
                hashBudgetExhausted = root.optBoolean("hash_budget_exhausted", false),
                totalBytes = ordered.sumOf { it.sizeBytes },
                snapshotDigest = ArtifactSnapshotPolicy.snapshotDigest(ordered),
            )
        } catch (t: Throwable) {
            null
        }
    }

    // --------------------------------------------------------------- file names

    /** Directory key for one root; only [A-Za-z0-9._-] survives, so no traversal is possible. */
    fun rootKey(kind: ArtifactRootKind, id: String): String {
        val prefix = if (kind == ArtifactRootKind.PROJECT_ROOT) "project_" else "session_"
        val safe = SAFE_KEY_REGEX.replace(id, "_").trim('.').take(48)
        return prefix + if (safe.isEmpty()) "root" else safe
    }

    /** Time stamped candidate name for a version record. */
    fun versionFileName(now: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
        fmt.timeZone = TimeZone.getDefault()
        return FILE_PREFIX + fmt.format(Date(now)) + FILE_SUFFIX
    }

    /** Insert a numeric suffix when a name is already taken (-2, -3, …). */
    fun uniqueName(candidate: String, existing: Set<String>): String {
        if (candidate !in existing) return candidate
        val stem = candidate.removeSuffix(FILE_SUFFIX)
        var n = 2
        while (true) {
            if (!candidate.contains(FILE_SUFFIX)) {
                val alt = "$stem-$n"
                if (alt !in existing) return alt
            } else {
                val alt = "$stem-$n$FILE_SUFFIX"
                if (alt !in existing) return alt
            }
            n += 1
            if (n > 9999) return "$stem-$n$FILE_SUFFIX"
        }
    }

    /** How many old records must be dropped so at most [max] remain. */
    fun pruneCount(existingCount: Int, max: Int = MAX_VERSIONS_PER_ROOT): Int =
        (existingCount - max).coerceAtLeast(0)

    /** True only for names this slice itself writes; anything else is never deleted. */
    fun isVersionFileName(name: String): Boolean = VERSION_FILE_REGEX.matches(name)

    /** Safe stem for export files (no path separators, bounded). */
    fun exportNamePrefix(raw: String): String {
        val safe = SAFE_KEY_REGEX.replace(raw, "_").trim('.').take(48)
        return if (safe.isEmpty()) "artifacts" else safe
    }

    // --------------------------------------------------------------------- diff

    /** Compare two snapshots purely by relative path. Read-only. */
    fun diff(
        before: ArtifactSnapshotPolicy.Snapshot,
        after: ArtifactSnapshotPolicy.Snapshot,
    ): SnapshotDiff {
        val beforeMap = before.entries.associateBy { it.relativePath }
        val afterMap = after.entries.associateBy { it.relativePath }
        val paths = (beforeMap.keys + afterMap.keys).toSortedSet()
        val changes = ArrayList<Change>(paths.size)
        for (path in paths) {
            val b = beforeMap[path]
            val a = afterMap[path]
            val kind = when {
                b == null && a != null -> ChangeKind.ADDED
                b != null && a == null -> ChangeKind.REMOVED
                b == null || a == null -> ChangeKind.UNKNOWN
                b.sha256.isEmpty() || a.sha256.isEmpty() -> ChangeKind.UNKNOWN
                b.sha256 == a.sha256 && b.sizeBytes == a.sizeBytes -> ChangeKind.UNCHANGED
                else -> ChangeKind.MODIFIED
            }
            changes.add(Change(relativePath = path, kind = kind, before = b, after = a))
        }
        val partial = before.truncated || after.truncated ||
            before.hashBudgetExhausted || after.hashBudgetExhausted ||
            before.entries.any { it.sha256.isEmpty() || !it.hashComplete } ||
            after.entries.any { it.sha256.isEmpty() || !it.hashComplete }
        return SnapshotDiff(
            beforeGeneratedAt = before.generatedAt,
            afterGeneratedAt = after.generatedAt,
            beforeDigest = before.snapshotDigest,
            afterDigest = after.snapshotDigest,
            beforeEntryCount = before.entries.size,
            afterEntryCount = after.entries.size,
            changes = changes,
            partial = partial,
            beforeTruncated = before.truncated,
            afterTruncated = after.truncated,
            beforeHashBudgetExhausted = before.hashBudgetExhausted,
            afterHashBudgetExhausted = after.hashBudgetExhausted,
        )
    }

    /** One display line per changed entry; unchanged entries are omitted. */
    fun renderLines(diff: SnapshotDiff, includeUnchanged: Boolean = false): List<String> {
        val out = ArrayList<String>()
        for (c in diff.changes) {
            val line = when (c.kind) {
                ChangeKind.ADDED -> "+ ${c.relativePath} (${ArtifactSnapshotPolicy.formatBytes(c.after?.sizeBytes ?: 0L)})"
                ChangeKind.REMOVED -> "- ${c.relativePath} (${ArtifactSnapshotPolicy.formatBytes(c.before?.sizeBytes ?: 0L)})"
                ChangeKind.MODIFIED -> buildString {
                    append("~ ").append(c.relativePath)
                    append(" (").append(ArtifactSnapshotPolicy.formatBytes(c.before?.sizeBytes ?: 0L))
                    append(" → ").append(ArtifactSnapshotPolicy.formatBytes(c.after?.sizeBytes ?: 0L))
                    append(", Δ").append(signed(c.sizeDelta)).append(")")
                }
                ChangeKind.UNKNOWN -> "? ${c.relativePath} (至少一侧未计算完整摘要)"
                ChangeKind.UNCHANGED -> "= ${c.relativePath}"
            }
            if (c.kind == ChangeKind.UNCHANGED && !includeUnchanged) continue
            out.add(line)
        }
        return out
    }

    /** Plain-text comparison, used for the export file. Bounded by [maxChars]. */
    fun renderText(diff: SnapshotDiff, maxChars: Int = MAX_EXPORT_CHARS): String {
        val head = StringBuilder()
        head.append("本地成果快照对比（只读文本，仅本机）\n")
        head.append("基线时间: ").append(ArtifactSnapshotPolicy.formatTimestamp(diff.beforeGeneratedAt)).append('\n')
        head.append("当前时间: ").append(ArtifactSnapshotPolicy.formatTimestamp(diff.afterGeneratedAt)).append('\n')
        head.append("基线摘要: ").append(diff.beforeDigest).append('\n')
        head.append("当前摘要: ").append(diff.afterDigest).append('\n')
        head.append("文件数: ").append(diff.beforeEntryCount).append(" → ").append(diff.afterEntryCount).append('\n')
        head.append("新增 ").append(diff.added)
            .append(" · 删除 ").append(diff.removed)
            .append(" · 修改 ").append(diff.modified)
            .append(" · 未变 ").append(diff.unchanged)
            .append(" · 未知 ").append(diff.unknown).append('\n')
        if (diff.partial) {
            head.append("注意: 至少一侧快照被截断或存在未完整摘要，未被列为变化的文件不能证明完全相同。\n")
        }
        head.append("说明: 这只是本地记录的元数据对比，不执行回滚，也不修改任何原始文件。\n\n")
        val lines = renderLines(diff, includeUnchanged = false)
        if (lines.isEmpty()) head.append("(没有可见变化)\n")
        val sb = StringBuilder(head)
        for (line in lines) {
            if (sb.length + line.length + 1 > maxChars) {
                sb.append("… (已截断，超出 ").append(maxChars).append(" 字符上限)\n")
                break
            }
            sb.append(line).append('\n')
        }
        val out = sb.toString()
        if (out.length <= maxChars) return out
        return out.take(maxChars.coerceAtLeast(0)) + "\n… (已截断)\n"
    }

    /** Short change label for the UI. */
    fun kindLabel(kind: ChangeKind): String = when (kind) {
        ChangeKind.ADDED -> "新增"
        ChangeKind.REMOVED -> "删除"
        ChangeKind.MODIFIED -> "修改"
        ChangeKind.UNCHANGED -> "未变"
        ChangeKind.UNKNOWN -> "未知"
    }

    private fun signed(delta: Long): String = when {
        delta > 0 -> "+$delta"
        delta < 0 -> delta.toString()
        else -> "0"
    }
}
