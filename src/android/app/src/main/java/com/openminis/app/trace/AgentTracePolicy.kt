package com.openminis.app.trace

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [Doro fusion / Rikka agent trace] Pure helpers for the trace file store.
 * No Android, no I/O: session/trace name validation, bounded pruning math,
 * file naming and small display formatters. Everything the file layer needs
 * to stay inside one session workspace is decided here so it can be unit
 * tested on a bare JVM.
 */
object AgentTracePolicy {

    const val MAX_TRACE_FILES_PER_SESSION = 20
    const val MAX_TRACE_FILE_BYTES = 1_500_000L
    const val MAX_READ_BYTES = 512 * 1024
    const val MAX_TRACE_ID_CHARS = 96

    /** A session id is one directory segment under minis-sessions/. */
    fun isSafeSessionId(name: String): Boolean {
        if (name.isEmpty() || name.length > 128) return false
        if (name == "." || name == "..") return false
        return name.none { it == '/' || it == '\\' || it == '\u0000' || it == '\n' || it == '\r' }
    }

    /** Trace id is the file name without the .jsonl extension. */
    fun isSafeTraceId(id: String): Boolean {
        if (id.isEmpty() || id.length > MAX_TRACE_ID_CHARS) return false
        if (id.contains("..")) return false
        return id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    fun traceFileName(epochMillis: Long): String = "agent-${stamp(epochMillis)}.jsonl"

    private fun stamp(epochMillis: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
        fmt.timeZone = TimeZone.getDefault()
        return fmt.format(Date(epochMillis))
    }

    /**
     * How many of the oldest files to delete before adding one new trace so
     * the session keeps at most [maxFiles]. Returns 0 when under budget.
     */
    fun pruneCount(existingCount: Int, maxFiles: Int = MAX_TRACE_FILES_PER_SESSION): Int {
        if (maxFiles <= 0) return 0
        val existing = existingCount.coerceAtLeast(0)
        if (existing < maxFiles) return 0
        return existing - maxFiles + 1
    }

    /** True when another line would exceed the per-trace byte budget. */
    fun wouldExceedFileCap(currentBytes: Long, lineBytes: Int, maxBytes: Long = MAX_TRACE_FILE_BYTES): Boolean =
        currentBytes + lineBytes > maxBytes

    /** Read cap: huge/corrupt files are bounded, never loaded whole into memory. */
    fun readLimit(fileSize: Long, maxBytes: Int = MAX_READ_BYTES): Int =
        when {
            fileSize <= 0L -> 0
            fileSize > maxBytes -> maxBytes
            else -> fileSize.toInt()
        }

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

    fun formatDuration(durationMs: Long): String {
        if (durationMs < 0) return "?"
        return if (durationMs < 1000) "${durationMs}ms" else String.format(Locale.US, "%.1fs", durationMs / 1000.0)
    }

    /** Human label for schema terminal states, plus legacy/empty cases. */
    fun terminalLabel(state: String): String = when (state) {
        "Succeeded" -> "成功结束"
        "Failed" -> "失败"
        "Cancelled" -> "已取消"
        "" -> "未收尾（可能是进行中或崩溃）"
        else -> state
    }

    fun terminalReasonLabel(reason: String): String = when (reason) {
        "completed_normally" -> "正常完成"
        "user_cancelled" -> "用户取消"
        "internal_error" -> "内部错误"
        "paused" -> "已暂停（可继续）"
        "" -> ""
        else -> reason
    }
}
