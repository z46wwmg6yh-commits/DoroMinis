package com.openminis.app.trace

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra multi-agent supervision] Pure JVM tests — DECLARED
 * ONLY, not run this round.
 *
 * They pin the advisory rules: repeated identical tool calls, repeated
 * failures of one tool, long runs, idle spinning, error bursts, unmatched
 * tool results, and the promise that a clean timeline yields no finding.
 */
class AgentSupervisionPolicyTest {

    private fun turn(n: Int) = JSONObject().put("type", "turn_start").put("turn", n)

    private fun call(tool: String, args: String) =
        JSONObject().put("type", "tool_call").put("tool", tool).put("args", args)

    private fun result(tool: String, success: Boolean) =
        JSONObject().put("type", "tool_result").put("tool", tool).put("success", success)

    private fun error(message: String) =
        JSONObject().put("type", "error").put("message", message)

    @Test
    fun cleanTimelineHasNoFinding() {
        val events = listOf(
            JSONObject().put("type", "trace_start").put("run_id", "r1"),
            turn(0),
            call("file_read", "{\"path\":\"a.txt\"}"),
            result("file_read", true),
            JSONObject().put("type", "trace_end").put("terminal_state", "Succeeded"),
        )
        val report = AgentSupervisionPolicy.evaluate(events)
        assertTrue(report.findings.isEmpty())
        assertFalse(report.needsAttention)
        assertEquals(1, report.turns)
        assertEquals(1, report.toolCalls)
        assertEquals(1, report.toolResults)
    }

    @Test
    fun repeatedIdenticalToolCallIsReportedButDifferentArgsAreNot() {
        val same = listOf(
            call("shell_execute", "{\"command\":\"ls\"}"),
            call("shell_execute", "{ \"command\": \"ls\" }"),
            call("shell_execute", "{\"command\":\"ls\"}"),
            result("shell_execute", true),
            result("shell_execute", true),
            result("shell_execute", true),
        )
        val report = AgentSupervisionPolicy.evaluate(same)
        assertTrue(report.findings.any { it.code == "repeat_tool_call" })
        assertTrue(report.needsAttention)

        val different = listOf(
            call("shell_execute", "{\"command\":\"ls\"}"),
            call("shell_execute", "{\"command\":\"pwd\"}"),
            call("shell_execute", "{\"command\":\"id\"}"),
        )
        val other = AgentSupervisionPolicy.evaluate(different)
        assertTrue(other.findings.none { it.code == "repeat_tool_call" })
    }

    @Test
    fun repeatedFailuresOfOneToolAreReported() {
        val events = listOf(
            call("browser_use", "a"),
            result("browser_use", false),
            call("browser_use", "b"),
            result("browser_use", false),
            call("browser_use", "c"),
            result("browser_use", false),
            call("file_read", "x"),
            result("file_read", true),
        )
        val report = AgentSupervisionPolicy.evaluate(events)
        assertEquals(3, report.failures)
        assertTrue(report.findings.any { it.code == "repeat_tool_failure" && it.detail.contains("browser_use") })
    }

    @Test
    fun longRunIsReportedOnlyAboveThreshold() {
        val atThreshold = (0 until AgentSupervisionPolicy.LONG_RUN_TURNS).map { turn(it) }
        val ok = AgentSupervisionPolicy.evaluate(atThreshold)
        assertTrue(ok.findings.none { it.code == "long_run" })
        // exactly at the threshold there are no tool calls and many turns -> idle instead
        assertTrue(ok.findings.any { it.code == "idle_turns" })

        val over = (0..AgentSupervisionPolicy.LONG_RUN_TURNS).map { turn(it) } + call("file_read", "x") + result("file_read", true)
        val reported = AgentSupervisionPolicy.evaluate(over)
        assertTrue(reported.findings.any { it.code == "long_run" })
    }

    @Test
    fun manyTurnsWithoutToolCallsIsIdle() {
        val events = (0 until AgentSupervisionPolicy.IDLE_TURNS_THRESHOLD).map { turn(it) }
        val report = AgentSupervisionPolicy.evaluate(events)
        assertTrue(report.findings.any { it.code == "idle_turns" })

        val withOneCall = events + call("file_read", "a") + result("file_read", true)
        val busy = AgentSupervisionPolicy.evaluate(withOneCall)
        assertTrue(busy.findings.none { it.code == "idle_turns" })
    }

    @Test
    fun errorBurstIsReported() {
        val events = listOf(
            error("e1"),
            error("e2"),
            error("e3"),
        )
        val report = AgentSupervisionPolicy.evaluate(events)
        assertEquals(3, report.errors)
        assertTrue(report.findings.any { it.code == "error_events" })
    }

    @Test
    fun unmatchedToolResultsAreOnlyAnInfoFinding() {
        val events = listOf(call("file_read", "a"), call("file_read", "b"), result("file_read", true))
        val report = AgentSupervisionPolicy.evaluate(events)
        val finding = report.findings.firstOrNull { it.code == "unmatched_tool_results" }
        assertTrue(finding != null)
        assertEquals(AgentSupervisionPolicy.Severity.INFO, finding!!.severity)
        assertFalse(report.needsAttention)
        assertTrue(AgentSupervisionPolicy.findingLine(finding).startsWith("[提示]"))
    }

    @Test
    fun findingLineTagsAttentionAndEmptyInputIsSafe() {
        val empty = AgentSupervisionPolicy.evaluate(emptyList())
        assertTrue(empty.findings.isEmpty())
        assertEquals(0, empty.turns)
        val attention = AgentSupervisionPolicy.Finding(
            code = "x",
            severity = AgentSupervisionPolicy.Severity.ATTENTION,
            detail = "detail",
        )
        assertTrue(AgentSupervisionPolicy.findingLine(attention).startsWith("[需注意]"))
    }
}
