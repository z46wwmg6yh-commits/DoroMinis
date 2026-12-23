package com.openminis.app.trace

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * [Doro fusion / Rikka agent trace] File-backed side of the recorder.
 *
 * Traces live in `<filesDir>/minis-sessions/<sessionId>/workspace/.traces/`
 * (the host side of `/var/minis/workspace/.traces`, the same location the
 * Rikka source uses). Only that one directory is written; the chat flow never
 * reads these files back and every failure here is swallowed so a broken or
 * full filesystem cannot disturb a conversation. Reads elsewhere in the app
 * (the trace screen) are strictly read-only.
 */
object AgentTraceStore {

    const val TRACES_SUBDIR = ".traces"
    const val TRACE_EXTENSION = ".jsonl"
    const val MAX_SESSIONS_SCANNED = 200
    const val MAX_SESSIONS_LISTED = 60
    const val MAX_FILES_LISTED = 20

    fun tracesDir(filesDir: File, sessionId: String, subdir: String? = null): File? {
        if (!AgentTracePolicy.isSafeSessionId(sessionId)) return null
        val base = File(filesDir, "minis-sessions/$sessionId/workspace")
        val safeSubdir = (subdir ?: TRACES_SUBDIR).let { if (AgentTracePolicy.isSafeSessionId(it)) it else TRACES_SUBDIR }
        return File(base, safeSubdir)
    }

    /**
     * Allocate a fresh trace file for one run and return a session writer, or
     * null when the directory cannot be created. Never throws to the caller.
     */
    fun startRun(
        filesDir: File,
        sessionId: String,
        provider: String,
        prompt: String,
        now: Long = System.currentTimeMillis(),
    ): AgentTraceSession? {
        if (!AgentTracePolicy.isSafeSessionId(sessionId)) return null
        val dir = tracesDir(filesDir, sessionId) ?: return null
        return try {
            if (!dir.isDirectory && !dir.mkdirs()) return null
            pruneOldFiles(dir)
            val file = allocateFile(dir, now) ?: return null
            val recorder = AgentTraceRecorder(appendLine = { line ->
                val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
                if (AgentTracePolicy.wouldExceedFileCap(file.length(), bytes.size)) {
                    throw IOException("trace file size cap reached")
                }
                FileOutputStream(file, true).use { it.write(bytes) }
            })
            val runId = UUID.randomUUID().toString()
            recorder.beginRun(
                runId = runId,
                sessionId = sessionId,
                provider = provider,
                prompt = prompt,
            )
            AgentTraceSession(
                traceId = file.name.removeSuffix(TRACE_EXTENSION),
                filePath = file.absolutePath,
                runId = runId,
                startMs = now,
                recorder = recorder,
            )
        } catch (t: Throwable) {
            null
        }
    }

    private fun allocateFile(dir: File, now: Long): File? {
        val base = AgentTracePolicy.traceFileName(now).removeSuffix(TRACE_EXTENSION)
        var candidate = File(dir, "$base$TRACE_EXTENSION")
        var suffix = 2
        while (candidate.exists() && suffix <= 50) {
            candidate = File(dir, "$base-$suffix$TRACE_EXTENSION")
            suffix++
        }
        if (candidate.exists()) return null
        return if (candidate.createNewFile()) candidate else null
    }

    /** Keep at most [AgentTracePolicy.MAX_TRACE_FILES_PER_SESSION] files; oldest removed first. */
    private fun pruneOldFiles(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(TRACE_EXTENSION) } ?: return
        val remove = AgentTracePolicy.pruneCount(files.size)
        if (remove <= 0) return
        files.sortedBy { it.lastModified() }.take(remove).forEach { runCatching { it.delete() } }
    }

    /**
     * Session ids that currently have at least one trace file, newest activity
     * first. Bounded: at most [MAX_SESSIONS_SCANNED] session folders are
     * inspected and none of them is walked recursively.
     */
    fun listSessionsWithTraces(filesDir: File): List<String> {
        val root = File(filesDir, "minis-sessions")
        val children = root.listFiles() ?: return emptyList()
        val found = ArrayList<Pair<String, Long>>()
        var scanned = 0
        for (child in children) {
            if (scanned >= MAX_SESSIONS_SCANNED) break
            if (!child.isDirectory) continue
            if (!AgentTracePolicy.isSafeSessionId(child.name)) continue
            scanned++
            val dir = File(File(child, "workspace"), TRACES_SUBDIR)
            if (!dir.isDirectory) continue
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(TRACE_EXTENSION) } ?: continue
            if (files.isEmpty()) continue
            found.add(child.name to files.maxOf { it.lastModified() })
        }
        return found.sortedByDescending { it.second }.take(MAX_SESSIONS_LISTED).map { it.first }
    }

    /** Trace files of one session, newest first; bounded and never recursive. */
    fun listTraceFiles(filesDir: File, sessionId: String): List<File> {
        val dir = tracesDir(filesDir, sessionId) ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(TRACE_EXTENSION) } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.take(MAX_FILES_LISTED)
    }

    /** Find one trace file by id inside the session trace directory only. */
    fun traceFile(filesDir: File, sessionId: String, traceId: String): File? {
        if (!AgentTracePolicy.isSafeTraceId(traceId)) return null
        val dir = tracesDir(filesDir, sessionId) ?: return null
        val file = File(dir, traceId + TRACE_EXTENSION)
        if (!file.isFile) return null
        val prefix = try {
            dir.canonicalFile.path + File.separator
        } catch (e: IOException) {
            return null
        }
        val canonical = try {
            file.canonicalFile.path
        } catch (e: IOException) {
            return null
        }
        return if (canonical.startsWith(prefix)) file else null
    }

    /** Read at most [AgentTracePolicy.MAX_READ_BYTES]; returns "" on failure. */
    fun readRaw(file: File): String = try {
        val limit = AgentTracePolicy.readLimit(file.length())
        if (limit <= 0) "" else file.inputStream().use { input ->
            val buf = ByteArray(limit)
            var read = 0
            while (read < limit) {
                val n = input.read(buf, read, limit - read)
                if (n <= 0) break
                read += n
            }
            String(buf, 0, read, Charsets.UTF_8)
        }
    } catch (t: Throwable) {
        ""
    }
}

/**
 * One run's writer. Thin wrapper over [AgentTraceRecorder] that stamps the
 * duration from the session start and never lets a trace failure escape.
 */
class AgentTraceSession(
    val traceId: String,
    val filePath: String,
    val runId: String,
    private val startMs: Long,
    private val recorder: AgentTraceRecorder,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var completed = false

    val sinkFailureCount: Int get() = recorder.sinkFailureCount

    fun turnStart(turn: Int) {
        runCatching { recorder.turnStart(turn) }
    }

    fun toolCall(turn: Int, toolId: String, name: String, argsJson: String) {
        runCatching { recorder.toolCall(turn, toolId, name, argsJson) }
    }

    fun toolResult(turn: Int, toolId: String, name: String, success: Boolean, output: String, durationMs: Long) {
        runCatching { recorder.toolResult(turn, toolId, name, success, output, durationMs) }
    }

    fun error(turn: Int?, phase: String, message: String) {
        runCatching { recorder.error(turn, phase, message) }
    }

    /** Write trace_end at most once; safe to call from a finally block. */
    fun finish(terminalState: String, terminalReason: String?, totalToolCalls: Int? = null, error: String? = null) {
        if (completed) return
        completed = true
        runCatching {
            recorder.endRun(
                terminalState = terminalState,
                terminalReason = terminalReason,
                durationMs = (clock() - startMs).coerceAtLeast(0L),
                totalToolCalls = totalToolCalls,
                error = error,
            )
        }
    }
}
