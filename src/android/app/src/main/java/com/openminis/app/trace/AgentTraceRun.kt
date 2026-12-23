package com.openminis.app.trace

import org.json.JSONObject

/**
 * [Doro fusion / Rikka agent trace] Read-side projection (pure JVM).
 *
 * Condenses one JSONL trace into the fields the viewer needs. Malformed lines
 * are skipped by [AgentTraceRecorder.parseWithRunContext] so a half-written
 * file still renders. Nothing here mutates or rewrites a trace file.
 */
data class TraceSummary(
    val traceId: String,
    val sessionId: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val provider: String,
    val promptPreview: String,
    val terminalState: String,
    val terminalReason: String,
    val durationMs: Long,
    val turns: Int,
    val toolCalls: Int,
    val toolFailures: Int,
    val error: String,
    val eventCount: Int,
)

data class TraceDetail(
    val summary: TraceSummary,
    val events: List<JSONObject>,
    val evidenceGaps: List<String>,
)

object AgentTraceReader {

    /** Build a summary + events from raw JSONL text. */
    fun read(
        traceId: String,
        sessionId: String,
        filePath: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
        raw: String,
    ): TraceDetail {
        val events = AgentTraceRecorder.parseWithRunContext(raw)
        val start = events.firstOrNull { it.optString("type") == AgentTraceRecorder.TYPE_TRACE_START }
        val end = events.lastOrNull { it.optString("type") == AgentTraceRecorder.TYPE_TRACE_END }
        val toolResultEvents = events.filter { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_RESULT }
        val terminalState = when {
            end == null -> ""
            end.optString("terminal_state").isNotEmpty() -> end.optString("terminal_state")
            else -> if (end.optBoolean("normal_exit", true)) "Succeeded" else "Failed"
        }
        val turnsInFooter = end?.optInt("turns", -1) ?: -1
        val turns = if (turnsInFooter >= 0) {
            turnsInFooter
        } else {
            events.count { it.optString("type") == AgentTraceRecorder.TYPE_TURN_START }
        }
        val summary = TraceSummary(
            traceId = traceId,
            sessionId = sessionId,
            filePath = filePath,
            sizeBytes = sizeBytes,
            lastModifiedMs = lastModifiedMs,
            provider = start?.optString("provider").orEmpty(),
            promptPreview = start?.optString("prompt_preview").takeUnless { it.isNullOrEmpty() }
                ?: start?.optString("prompt").orEmpty(),
            terminalState = terminalState,
            terminalReason = end?.optString("terminal_reason").orEmpty(),
            durationMs = end?.optLong("duration_ms", -1L) ?: -1L,
            turns = turns,
            toolCalls = events.count { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_CALL },
            toolFailures = toolResultEvents.count { !it.optBoolean("success", true) },
            error = end?.optString("error").orEmpty(),
            eventCount = events.size,
        )
        return TraceDetail(summary = summary, events = events, evidenceGaps = evidenceGaps(events))
    }

    /** Same as [read] but only the summary header (events still parsed, file is capped). */
    fun summarize(
        traceId: String,
        sessionId: String,
        filePath: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
        raw: String,
    ): TraceSummary = read(traceId, sessionId, filePath, sizeBytes, lastModifiedMs, raw).summary

    /**
     * What this trace cannot prove. Mirrors the source audit in a smaller
     * shape: a missing start/end or a missing terminal state is reported
     * rather than hidden.
     */
    fun evidenceGaps(events: List<JSONObject>): List<String> {
        if (events.isEmpty()) return listOf("没有可解析的事件")
        val gaps = ArrayList<String>()
        val starts = events.filter { it.optString("type") == AgentTraceRecorder.TYPE_TRACE_START }
        if (starts.isEmpty()) gaps.add("缺少 trace_start")
        if (starts.isNotEmpty() && starts.first().optString("run_id").isEmpty()) gaps.add("trace_start 缺少 run_id")
        val ends = events.filter { it.optString("type") == AgentTraceRecorder.TYPE_TRACE_END }
        if (ends.isEmpty()) {
            gaps.add("缺少 trace_end（运行未收尾）")
        } else {
            val end = ends.last()
            if (end.optString("terminal_state").isEmpty() && !end.has("normal_exit")) gaps.add("trace_end 缺少终态")
            if (!end.has("duration_ms")) gaps.add("trace_end 缺少耗时")
        }
        return gaps
    }

    /** One display line per event; fields were already redacted/capped by the recorder. */
    fun eventLine(e: JSONObject): String = when (e.optString("type")) {
        AgentTraceRecorder.TYPE_TRACE_START -> buildString {
            append("开始")
            val provider = e.optString("provider")
            if (provider.isNotEmpty()) append(" · provider=$provider")
            val prompt = e.optString("prompt_preview").ifEmpty { e.optString("prompt") }
            if (prompt.isNotEmpty()) append(" · prompt=${prompt.take(120)}")
        }
        AgentTraceRecorder.TYPE_TURN_START -> "第 ${e.optInt("turn", -1) + 1} 轮开始"
        AgentTraceRecorder.TYPE_TOOL_CALL -> buildString {
            append("→ ").append(e.optString("tool").ifEmpty { "?" })
            val args = e.optString("args")
            if (args.isNotEmpty()) append("(").append(args.take(160)).append(")")
        }
        AgentTraceRecorder.TYPE_TOOL_RESULT -> buildString {
            append("← ").append(e.optString("tool").ifEmpty { "?" })
            append(if (e.optBoolean("success", true)) " 成功" else " 失败")
            val dur = e.optLong("duration_ms", -1)
            if (dur >= 0) append(" · ").append(AgentTracePolicy.formatDuration(dur))
            val out = e.optString("output")
            if (out.isNotEmpty()) append(" · ").append(out.take(160).replace("\n", " "))
        }
        AgentTraceRecorder.TYPE_ERROR -> buildString {
            append("错误")
            val phase = e.optString("phase")
            if (phase.isNotEmpty()) append("[").append(phase).append("]")
            append(" ").append(e.optString("message").take(200))
        }
        AgentTraceRecorder.TYPE_TRACE_END -> buildString {
            append("结束 · ").append(AgentTracePolicy.terminalLabel(e.optString("terminal_state")))
            val reason = AgentTracePolicy.terminalReasonLabel(e.optString("terminal_reason"))
            if (reason.isNotEmpty()) append("（").append(reason).append("）")
            val dur = e.optLong("duration_ms", -1)
            if (dur >= 0) append(" · ").append(AgentTracePolicy.formatDuration(dur))
            val err = e.optString("error")
            if (err.isNotEmpty()) append(" · ").append(err.take(160))
        }
        else -> {
            val type = e.optString("type").ifEmpty { "?" }
            type
        }
    }
}
