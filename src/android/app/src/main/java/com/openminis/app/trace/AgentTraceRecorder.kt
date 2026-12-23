package com.openminis.app.trace

import org.json.JSONObject

/**
 * [Doro fusion / Rikka agent trace] Minimal pure-JVM JSONL recorder.
 *
 * Adapted from rikka-ubuntu `tools/AgentTraceRecorder.kt` (schema 2.0 subset)
 * without importing the source run-control models. It records ONE agent run
 * as structured events: trace_start, turn_start, tool_call, tool_result,
 * error and trace_end. There is no Android, database, network or clock
 * dependency beyond injected `appendLine` / `clock`, so it is JVM-testable.
 *
 * Contracts kept from the source:
 *  - a failing sink NEVER breaks the chat: appendLine exceptions are caught
 *    and counted in [sinkFailureCount];
 *  - trace_end is written at most once per run ([isTerminalWritten]);
 *  - every write is serialised on one lock, so concurrent tool coroutines
 *    cannot interleave a JSONL line;
 *  - free text is redacted then truncated (prompt 300, args 500, output
 *    1500, error 500 chars). Redaction is a last-resort net, not permission
 *    to record secrets.
 */
class AgentTraceRecorder(
    private val appendLine: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    companion object {
        const val TYPE_TRACE_START = "trace_start"
        const val TYPE_TURN_START = "turn_start"
        const val TYPE_TOOL_CALL = "tool_call"
        const val TYPE_TOOL_RESULT = "tool_result"
        const val TYPE_TRACE_END = "trace_end"
        const val TYPE_ERROR = "error"

        const val SCHEMA_VERSION = "2.0"

        const val PROMPT_MAX_LENGTH = 300
        const val ARGS_MAX_LENGTH = 500
        const val OUTPUT_MAX_LENGTH = 1500
        const val ERROR_MAX_LENGTH = 500

        private val SK_PATTERN = Regex("""sk-[A-Za-z0-9_-]{8,}""")
        private val GHP_PATTERN = Regex("""ghp_[A-Za-z0-9]{20,}""")
        private val BEARER_PATTERN = Regex("""(?i)bearer\s+[A-Za-z0-9._~+/=-]{10,}""")
        private val KEY_VALUE_PATTERN =
            Regex("""(?i)(api[_-]?key|token|secret|password)(["']?\s*[:=]\s*["']?)[A-Za-z0-9_./+-]{8,}""")

        /** Mask common credential shapes. Not a security boundary; last resort only. */
        fun redactSecrets(s: String): String {
            var out = s
            out = out.replace(SK_PATTERN, "sk-***")
            out = out.replace(GHP_PATTERN, "ghp_***")
            out = out.replace(BEARER_PATTERN, "Bearer ***")
            out = out.replace(KEY_VALUE_PATTERN, "\$1\$2***")
            return out
        }

        /** Redact first, then truncate, so a secret cannot be cut below matching length. */
        fun sanitize(s: String, max: Int): String {
            val redacted = redactSecrets(s)
            return if (redacted.length <= max) redacted else redacted.take(max) + "…"
        }

        /** Parse JSONL; malformed lines are skipped so a partial write cannot break the view. */
        fun parse(raw: String): List<JSONObject> {
            if (raw.isBlank()) return emptyList()
            val out = ArrayList<JSONObject>()
            raw.lineSequence().forEach { line ->
                val t = line.trim()
                if (t.isEmpty()) return@forEach
                runCatching { JSONObject(t) }
                    .onSuccess { obj -> if (obj.has("type")) out.add(obj) }
            }
            return out
        }

        /**
         * Parse and fill run_id / session_id from the first trace_start when an
         * event has none. Existing values are never overwritten.
         */
        fun parseWithRunContext(raw: String): List<JSONObject> {
            val events = parse(raw)
            var runId = ""
            var sessionId = ""
            events.forEach { e ->
                when (e.optString("type")) {
                    TYPE_TRACE_START -> {
                        runId = e.optString("run_id", runId)
                        sessionId = e.optString("session_id", sessionId)
                    }
                    else -> {
                        if (!e.has("run_id")) e.put("run_id", runId)
                        if (!e.has("session_id")) e.put("session_id", sessionId)
                    }
                }
            }
            return events
        }

        /** Errors = explicit error events plus failed tool results. */
        fun filterErrors(events: List<JSONObject>): List<JSONObject> =
            events.filter { e ->
                when (e.optString("type")) {
                    TYPE_ERROR -> true
                    TYPE_TOOL_RESULT -> !e.optBoolean("success", true)
                    else -> false
                }
            }
    }

    private val writeLock = Any()
    private var activeRunId: String = ""
    private var activeSessionId: String = ""
    private var terminalWritten = false
    private var failedWriteCount = 0

    /** Number of appendLine failures swallowed so far (never thrown to the chat). */
    val sinkFailureCount: Int get() = synchronized(writeLock) { failedWriteCount }

    /** True once trace_end has been committed for this run. */
    val isTerminalWritten: Boolean get() = synchronized(writeLock) { terminalWritten }

    fun beginRun(
        runId: String,
        sessionId: String,
        provider: String,
        prompt: String,
        providerCount: Int = 0,
        toolCount: Int = 0,
    ) {
        synchronized(writeLock) {
            activeRunId = runId
            activeSessionId = sessionId
            terminalWritten = false
        }
        write(TYPE_TRACE_START) {
            put("trace_schema_version", SCHEMA_VERSION)
            put("run_id", runId)
            put("session_id", sessionId)
            put("created_at_epoch_ms", clock())
            put("prompt_preview", sanitize(prompt, PROMPT_MAX_LENGTH))
            put("provider_count", providerCount)
            put("tool_count", toolCount)
            // legacy 1.0 fields kept for older readers
            put("session", sessionId)
            put("provider", provider)
            put("prompt", sanitize(prompt, PROMPT_MAX_LENGTH))
        }
    }

    fun turnStart(turn: Int) {
        write(TYPE_TURN_START) { put("turn", turn) }
    }

    fun toolCall(turn: Int, toolId: String, name: String, argsJson: String) {
        write(TYPE_TOOL_CALL) {
            put("turn", turn)
            put("tool_id", toolId)
            put("tool", name)
            put("args", sanitize(argsJson, ARGS_MAX_LENGTH))
        }
    }

    fun toolResult(
        turn: Int,
        toolId: String,
        name: String,
        success: Boolean,
        output: String,
        durationMs: Long,
    ) {
        write(TYPE_TOOL_RESULT) {
            put("turn", turn)
            put("tool_id", toolId)
            put("tool", name)
            put("success", success)
            put("duration_ms", durationMs)
            put("output", sanitize(output, OUTPUT_MAX_LENGTH))
        }
    }

    fun error(turn: Int?, phase: String, message: String) {
        write(TYPE_ERROR) {
            turn?.let { put("turn", it) }
            put("phase", phase)
            put("message", sanitize(message, ERROR_MAX_LENGTH))
        }
    }

    /**
     * Terminal event. Only the first call per run writes a line; later calls
     * are no-ops so a retry/unwind cannot emit two verdicts.
     */
    fun endRun(
        terminalState: String,
        terminalReason: String? = null,
        durationMs: Long,
        totalToolCalls: Int? = null,
        error: String? = null,
    ) {
        synchronized(writeLock) {
            if (terminalWritten) return
            terminalWritten = true
            val line = buildLine(TYPE_TRACE_END) {
                put("terminal_state", terminalState)
                terminalReason?.takeIf { it.isNotEmpty() }?.let { put("terminal_reason", it) }
                put("duration_ms", durationMs)
                totalToolCalls?.let { put("total_tool_calls", it) }
                error?.takeIf { it.isNotEmpty() }?.let { put("error", sanitize(it, ERROR_MAX_LENGTH)) }
            }
            runCatching { appendLine(line) }.onFailure { failedWriteCount++ }
        }
    }

    private fun write(type: String, block: JSONObject.() -> Unit) {
        val line = buildLine(type, block)
        synchronized(writeLock) {
            runCatching { appendLine(line) }.onFailure { failedWriteCount++ }
        }
    }

    private fun buildLine(type: String, block: JSONObject.() -> Unit): String {
        val obj = JSONObject()
        obj.put("type", type)
        obj.put("ts", clock())
        if (activeRunId.isNotEmpty() && type != TYPE_TRACE_START) obj.put("run_id", activeRunId)
        if (activeSessionId.isNotEmpty() && type != TYPE_TRACE_START) obj.put("session_id", activeSessionId)
        obj.block()
        return obj.toString()
    }
}
