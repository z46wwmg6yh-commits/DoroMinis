package com.openminis.app.mcp.server

import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * [P6/local-mcp-server] Pure (JVM-only, no Android imports) workspace access
 * rules for the read-only local MCP server.
 *
 * Everything a client can reach lives under ONE root directory
 * (`<filesDir>/minis-global/shared/<rootName>`, see [LocalMcpServer.rootDir]).
 * Nothing here touches the network, the agent tool registry or any Android
 * API, so the whole policy is unit-testable on a plain JVM.
 *
 * Path policy (applied to every client-supplied path):
 *  - rejected: empty (where a file is required), > [MAX_PATH_LENGTH], NUL byte,
 *    any C0 control character, backslash, drive-style prefix (`C:`),
 *    percent-encoded traversal is NOT decoded (a literal `%2e%2e` is just a
 *    name — there is no decoder here, so it can never turn into `..`),
 *    a leading `/` (absolute), any `.` or `..` segment, empty segments (`a//b`).
 *  - after joining, the canonical path must equal the canonical root joined
 *    with the same segments. Any difference means a symlink (or a platform
 *    normalisation surprise) was involved, and the request is refused — so a
 *    symlink pointing outside the root, and equally a symlink inside the root,
 *    never gets read. Directories are never readable as files.
 *  - reads are bounded: [MAX_READ_BYTES] read from disk at most,
 *    [MAX_READ_CHARS] characters returned, [MAX_READ_LINES] lines returned; a
 *    NUL byte in the first [BINARY_SNIFF_BYTES] marks the file as binary and
 *    it is refused instead of being dumped as mojibake.
 */
object McpWorkspace {
    /** Default sub-directory name under the app's shared bucket. */
    const val DEFAULT_ROOT_NAME = "doro-mcp"
    const val MAX_PATH_LENGTH = 400
    const val MAX_READ_BYTES = 256 * 1024
    const val MAX_READ_CHARS = 48_000
    const val MAX_READ_LINES = 2_000
    const val MAX_SUMMARY_ENTRIES = 200
    const val MAX_SUMMARY_DEPTH = 3
    const val BINARY_SNIFF_BYTES = 8 * 1024

    /** Validated single-segment root name; falls back to [DEFAULT_ROOT_NAME]. */
    fun rootName(raw: String?): String {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty() || name.length > 64) return DEFAULT_ROOT_NAME
        if (name == "." || name == "..") return DEFAULT_ROOT_NAME
        if (name.any { it == '/' || it == '\\' || it.code < 0x20 || it == ':' }) return DEFAULT_ROOT_NAME
        return name
    }

    /**
     * Splits a client path into clean relative segments, or null when the path
     * violates the policy above. [allowBlank] lets `workspace_summary` address
     * the root itself.
     */
    fun sanitizeRelativePath(raw: String?, allowBlank: Boolean = false): List<String>? {
        val path = raw?.trim().orEmpty()
        if (path.isEmpty()) return if (allowBlank) emptyList() else null
        if (path.length > MAX_PATH_LENGTH) return null
        if (path.any { it == '\u0000' || it.code < 0x20 || it == '\\' }) return null
        if (path.startsWith("/")) return null
        if (path.length >= 2 && path[1] == ':') return null
        val parts = path.split('/')
        val out = ArrayList<String>(parts.size)
        for ((index, part) in parts.withIndex()) {
            if (part.isEmpty()) {
                // a single trailing slash is tolerated, `a//b` is not
                if (index == parts.lastIndex) continue
                return null
            }
            if (part == "." || part == "..") return null
            out += part
        }
        return out
    }

    /** Canonical root directory; null when the root does not exist yet. */
    fun canonicalRoot(root: File): File? {
        val canonical = try {
            root.canonicalFile
        } catch (_: IOException) {
            return null
        }
        return if (canonical.isDirectory) canonical else null
    }

    sealed class Resolution {
        data class Ok(val file: File, val relative: String) : Resolution()
        data class Rejected(val reason: String) : Resolution()
    }

    /** Resolves [raw] under [root]; see the class comment for the policy. */
    fun resolve(root: File, raw: String?, allowBlank: Boolean = false): Resolution {
        val parts = sanitizeRelativePath(raw, allowBlank)
            ?: return Resolution.Rejected("invalid path")
        val canonical = canonicalRoot(root)
            ?: return Resolution.Rejected("workspace root is not available")
        val expected = if (parts.isEmpty()) canonical else File(canonical, parts.joinToString(File.separator))
        val actual = try {
            expected.canonicalFile
        } catch (_: IOException) {
            return Resolution.Rejected("path cannot be resolved")
        }
        // canonicalFile() follows symlinks and collapses ".."; anything other
        // than the literal join means a link (or odd normalisation) was in play.
        if (actual.path != expected.path) return Resolution.Rejected("path leaves the workspace root or uses a symlink")
        if (!actual.exists()) return Resolution.Rejected("not found")
        return Resolution.Ok(actual, parts.joinToString("/"))
    }

    data class ReadOutcome(
        val ok: Boolean,
        val error: String? = null,
        val relative: String = "",
        val bytesRead: Int = 0,
        val totalBytes: Long = 0,
        val linesReturned: Int = 0,
        val truncated: Boolean = false,
        val content: String? = null,
    )

    /**
     * Reads a regular file under [root]. Returns at most [maxBytes] from disk
     * and at most [maxChars] / [MAX_READ_LINES] in the reply; `truncated`
     * reports which of those cut the result short.
     */
    fun readText(
        root: File,
        raw: String?,
        maxBytes: Int = MAX_READ_BYTES,
        maxChars: Int = MAX_READ_CHARS,
        maxLines: Int = MAX_READ_LINES,
    ): ReadOutcome {
        val cap = maxBytes.coerceIn(1, MAX_READ_BYTES)
        val resolved = resolve(root, raw, allowBlank = false)
        if (resolved is Resolution.Rejected) return ReadOutcome(ok = false, error = resolved.reason)
        val hit = resolved as Resolution.Ok
        val file = hit.file
        if (!file.isFile) return ReadOutcome(ok = false, error = "not a regular file", relative = hit.relative)

        val total = file.length()
        val buffer = ByteArray(minOf(total, cap.toLong()).toInt().coerceAtLeast(0))
        var read = 0
        try {
            FileInputStream(file).use { input ->
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n < 0) break
                    read += n
                }
            }
        } catch (_: IOException) {
            return ReadOutcome(ok = false, error = "read failed", relative = hit.relative)
        }
        if (read == 0 && total > 0) return ReadOutcome(ok = false, error = "read failed", relative = hit.relative)

        val sniff = minOf(read, BINARY_SNIFF_BYTES)
        for (i in 0 until sniff) {
            if (buffer[i].toInt() == 0) {
                return ReadOutcome(
                    ok = false,
                    error = "binary file not supported",
                    relative = hit.relative,
                    totalBytes = total,
                )
            }
        }

        var text = String(buffer, 0, read, Charsets.UTF_8)
        var truncated = read < total || read < buffer.size
        if (text.length > maxChars) {
            text = text.substring(0, maxChars)
            truncated = true
        }
        val lines = splitLines(text)
        if (lines.size > maxLines) {
            text = lines.take(maxLines).joinToString("\n")
            truncated = true
        }
        return ReadOutcome(
            ok = true,
            relative = hit.relative,
            bytesRead = read,
            totalBytes = total,
            linesReturned = splitLines(text).size,
            truncated = truncated,
            content = text,
        )
    }

    private fun splitLines(text: String): List<String> =
        if (text.isEmpty()) emptyList() else text.split("\n")

    data class SummaryEntry(val path: String, val directory: Boolean, val size: Long)

    data class SummaryOutcome(
        val ok: Boolean,
        val error: String? = null,
        val relative: String = "",
        val entries: List<SummaryEntry> = emptyList(),
        val truncated: Boolean = false,
        val fileCount: Int = 0,
        val directoryCount: Int = 0,
        val totalBytes: Long = 0,
    )

    /**
     * Lists [raw] (default: the root) up to [maxDepth] levels below it. Symlinks
     * are skipped outright (never followed, never listed), entries are sorted
     * by path and capped at [maxEntries].
     */
    fun summarize(
        root: File,
        raw: String? = null,
        maxEntries: Int = MAX_SUMMARY_ENTRIES,
        maxDepth: Int = MAX_SUMMARY_DEPTH,
    ): SummaryOutcome {
        val cap = maxEntries.coerceIn(1, MAX_SUMMARY_ENTRIES)
        val resolved = resolve(root, raw, allowBlank = true)
        if (resolved is Resolution.Rejected) return SummaryOutcome(ok = false, error = resolved.reason)
        val hit = resolved as Resolution.Ok
        if (!hit.file.isDirectory) return SummaryOutcome(ok = false, error = "not a directory", relative = hit.relative)

        val collected = ArrayList<SummaryEntry>()
        var truncated = false
        var files = 0
        var dirs = 0
        var bytes = 0L

        fun walk(dir: File, prefix: String, depth: Int) {
            if (depth > maxDepth) return
            val children = try {
                dir.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: return
            for (child in children.sortedBy { it.name }) {
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                // canonical != literal join -> symlink (or odd normalisation): skip
                val canonical = try {
                    child.canonicalFile
                } catch (_: IOException) {
                    continue
                }
                if (canonical.path != child.path) continue
                val isDir = child.isDirectory
                val size = if (isDir) 0L else child.length()
                if (isDir) dirs++ else {
                    files++
                    bytes += size
                }
                if (collected.size < cap) {
                    collected += SummaryEntry(rel, isDir, size)
                } else {
                    truncated = true
                }
                if (isDir) walk(child, rel, depth + 1)
            }
        }
        walk(hit.file, hit.relative, 1)
        return SummaryOutcome(
            ok = true,
            relative = hit.relative,
            entries = collected,
            truncated = truncated,
            fileCount = files,
            directoryCount = dirs,
            totalBytes = bytes,
        )
    }
}
