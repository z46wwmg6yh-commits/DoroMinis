package com.openminis.app.trace

import org.json.JSONObject

/**
 * [Doro fusion / Ultra multi-agent supervision — read-only advisory slice]
 * PURE policy: no Android, no I/O, no execution.
 *
 * It looks at the events of ONE already-recorded trace and reports patterns a
 * human supervisor would want pointed out: the exact same tool call repeated,
 * the same tool failing over and over, a very long run, a run that burned many
 * turns without calling any tool, many error events, or tool calls whose
 * results are missing.
 *
 * Hard boundary: this is ADVICE ONLY. Nothing here interrupts a run, retries
 * a tool, spawns or stops a sub agent, changes permissions, writes a file or
 * sends anything over the network. It reads what the recorder already wrote
 * and returns findings the trace page displays; a finding is never proof of a
 * fault, and an empty list is not proof that a run was healthy.
 */
object AgentSupervisionPolicy {

    /** Same tool + same arguments repeated this many times or more. */
    const val REPEAT_TOOL_THRESHOLD = 3

    /** Same tool failing this many times or more. */
    const val REPEAT_FAILURE_THRESHOLD = 3

    /** Turns in one run above this are reported as a long run. */
    const val LONG_RUN_TURNS = 40

    /** Turns at or above this with zero tool calls are reported as idle spinning. */
    const val IDLE_TURNS_THRESHOLD = 6

    /** Error events at or above this are reported. */
    const val ERROR_THRESHOLD = 3

    enum class Severity { INFO, ATTENTION }

    data class Finding(
        val code: String,
        val severity: Severity,
        val detail: String,
    )

    data class Report(
        val findings: List<Finding>,
        val turns: Int,
        val toolCalls: Int,
        val toolResults: Int,
        val failures: Int,
        val errors: Int,
    ) {
        val needsAttention: Boolean get() = findings.any { it.severity == Severity.ATTENTION }
    }

    /** Evaluate one trace timeline. Pure, deterministic, never throws. */
    fun evaluate(events: List<JSONObject>): Report {
        val turns = events.count { it.optString("type") == AgentTraceRecorder.TYPE_TURN_START }
        val calls = events.filter { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_CALL }
        val results = events.filter { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_RESULT }
        val failures = results.filter { !it.optBoolean("success", true) }
        val errors = events.count { it.optString("type") == AgentTraceRecorder.TYPE_ERROR }

        val findings = ArrayList<Finding>()

        // 1) identical tool call repeated
        val callGroups = calls.groupBy { signature(it) }
        callGroups.entries
            .filter { it.key.isNotEmpty() && it.value.size >= REPEAT_TOOL_THRESHOLD }
            .sortedByDescending { it.value.size }
            .take(3)
            .forEach { (sig, list) ->
                findings.add(
                    Finding(
                        code = "repeat_tool_call",
                        severity = Severity.ATTENTION,
                        detail = "同一工具调用重复 ${list.size} 次：${sig.take(120)}",
                    ),
                )
            }

        // 2) same tool failing repeatedly
        val failGroups = failures.groupBy { it.optString("tool") }
        failGroups.entries
            .filter { it.key.isNotEmpty() && it.value.size >= REPEAT_FAILURE_THRESHOLD }
            .sortedByDescending { it.value.size }
            .take(3)
            .forEach { (tool, list) ->
                findings.add(
                    Finding(
                        code = "repeat_tool_failure",
                        severity = Severity.ATTENTION,
                        detail = "${tool} 连续失败 ${list.size} 次",
                    ),
                )
            }

        // 3) very long run
        if (turns > LONG_RUN_TURNS) {
            findings.add(
                Finding(
                    code = "long_run",
                    severity = Severity.ATTENTION,
                    detail = "本次运行 $turns 轮，超过 $LONG_RUN_TURNS 轮观察阈值",
                ),
            )
        }

        // 4) many turns without any tool call
        if (turns >= IDLE_TURNS_THRESHOLD && calls.isEmpty()) {
            findings.add(
                Finding(
                    code = "idle_turns",
                    severity = Severity.ATTENTION,
                    detail = "$turns 轮内没有任何工具调用，可能只是空转或纯文本回复",
                ),
            )
        }

        // 5) many error events
        if (errors >= ERROR_THRESHOLD) {
            findings.add(
                Finding(
                    code = "error_events",
                    severity = Severity.ATTENTION,
                    detail = "记录了 $errors 条 error 事件",
                ),
            )
        }

        // 6) calls without results (or the reverse) — a possible trace gap, not a verdict
        if (calls.size != results.size) {
            findings.add(
                Finding(
                    code = "unmatched_tool_results",
                    severity = Severity.INFO,
                    detail = "工具调用 ${calls.size} 次，工具结果 ${results.size} 条，数量不一致",
                ),
            )
        }

        return Report(
            findings = findings,
            turns = turns,
            toolCalls = calls.size,
            toolResults = results.size,
            failures = failures.size,
            errors = errors,
        )
    }

    /** One display line per finding. */
    fun findingLine(f: Finding): String {
        val tag = if (f.severity == Severity.ATTENTION) "需注意" else "提示"
        return "[$tag] " + f.detail
    }

    /** Stable identity for "same tool with the same arguments". */
    private fun signature(call: JSONObject): String {
        val tool = call.optString("tool").trim()
        if (tool.isEmpty()) return ""
        val args = call.optString("args").replace(Regex("\\s+"), "")
        return "$tool($args)"
    }
}
