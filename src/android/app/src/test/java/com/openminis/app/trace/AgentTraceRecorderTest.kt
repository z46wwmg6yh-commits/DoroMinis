package com.openminis.app.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka agent trace] Pure JVM tests — DECLARED ONLY, not run
 * this round (no Gradle / cloud build). They pin the recorder contract:
 * redaction before truncation, sink failures never escape, terminal event is
 * written at most once, malformed lines are skipped on read, and the file
 * policy stays bounded.
 */
class AgentTraceRecorderTest {

    private class Harness {
        val lines = ArrayList<String>()
        var failSink = false
        var now = 1_700_000_000_000L
        val recorder = AgentTraceRecorder(
            appendLine = { line ->
                if (failSink) throw IllegalStateException("disk full")
                lines.add(line)
            },
            clock = { now },
        )
        fun types(): List<String> = lines.map { org.json.JSONObject(it).optString("type") }
    }

    @Test
    fun redactsCommonCredentialShapes() {
        assertEquals("key=sk-***", AgentTraceRecorder.redactSecrets("key=sk-abcdefgh12345678"))
        assertEquals("token ghp_***", AgentTraceRecorder.redactSecrets("token ghp_abcdefghijklmnopqrstuvwx"))
        assertEquals("Authorization: Bearer ***", AgentTraceRecorder.redactSecrets("Authorization: Bearer abcdefghijklmnop"))
        assertTrue(AgentTraceRecorder.redactSecrets("api_key=12345678abcd").contains("***"))
        // Non-secret text is left alone.
        assertEquals("plain text 123", AgentTraceRecorder.redactSecrets("plain text 123"))
    }

    @Test
    fun sanitizeRedactsThenTruncates() {
        val secret = "sk-abcdefgh12345678"
        val out = AgentTraceRecorder.sanitize("prefix $secret suffix", 12)
        assertFalse(out.contains(secret))
        assertTrue(out.endsWith("…"))
        assertTrue(out.length <= 13)
        // Long non-secret text respects the cap with ellipsis.
        val long = AgentTraceRecorder.sanitize("a".repeat(600), AgentTraceRecorder.ARGS_MAX_LENGTH)
        assertEquals(AgentTraceRecorder.ARGS_MAX_LENGTH + 1, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun sinkFailureIsSwallowedAndCounted() {
        val h = Harness()
        h.failSink = true
        h.recorder.beginRun("run-1", "sid", "OpenAIProvider", "hello")
        h.recorder.toolCall(0, "t1", "shell_execute", "{}")
        h.recorder.endRun("Succeeded", "completed_normally", 12)
        // No exception reached the caller; every failed write is counted.
        assertEquals(3, h.recorder.sinkFailureCount)
        assertTrue(h.lines.isEmpty())
    }

    @Test
    fun terminalEventIsWrittenAtMostOnce() {
        val h = Harness()
        h.recorder.beginRun("run-1", "sid", "OpenAIProvider", "hello")
        h.recorder.endRun("Succeeded", "completed_normally", 10)
        h.recorder.endRun("Failed", "internal_error", 99, error = "late")
        assertEquals(1, h.types().count { it == AgentTraceRecorder.TYPE_TRACE_END })
        val end = org.json.JSONObject(h.lines.last())
        assertEquals("Succeeded", end.optString("terminal_state"))
        assertEquals("completed_normally", end.optString("terminal_reason"))
        assertEquals(10L, end.optLong("duration_ms"))
    }

    @Test
    fun eventsCarryRunContextAndCappedFields() {
        val h = Harness()
        h.recorder.beginRun("run-9", "session-a", "AnthropicProvider", "p".repeat(1000))
        h.recorder.turnStart(0)
        h.recorder.toolCall(0, "tool-1", "file_write", "x".repeat(4000))
        h.recorder.toolResult(0, "tool-1", "file_write", false, "y".repeat(9000), 42)
        h.recorder.error(0, "tool", "z".repeat(2000))
        val events = AgentTraceRecorder.parseWithRunContext(h.lines.joinToString("\n"))
        assertEquals(5, events.size)
        val start = events.first()
        assertEquals(AgentTraceRecorder.SCHEMA_VERSION, start.optString("trace_schema_version"))
        assertEquals("run-9", start.optString("run_id"))
        val call = events.first { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_CALL }
        assertEquals("run-9", call.optString("run_id"))
        assertEquals("session-a", call.optString("session_id"))
        assertTrue(call.optString("args").length <= AgentTraceRecorder.ARGS_MAX_LENGTH + 1)
        val result = events.first { it.optString("type") == AgentTraceRecorder.TYPE_TOOL_RESULT }
        assertTrue(result.optString("output").length <= AgentTraceRecorder.OUTPUT_MAX_LENGTH + 1)
        assertFalse(result.optBoolean("success", true))
        assertEquals(2, AgentTraceRecorder.filterErrors(events).size)
        val err = events.first { it.optString("type") == AgentTraceRecorder.TYPE_ERROR }
        assertTrue(err.optString("message").length <= AgentTraceRecorder.ERROR_MAX_LENGTH + 1)
        assertEquals(1, AgentTraceRecorder.filterErrors(events).size)
    }

    @Test
    fun parseSkipsMalformedLinesAndFillsMissingContext() {
        val raw = listOf(
            "",
            "not json",
            "{\"type\":\"trace_start\",\"run_id\":\"r1\",\"session_id\":\"s1\"}",
            "{\"type\":\"tool_call\",\"tool\":\"x\"}",
            "{\"no_type\":true}",
            "{\"type\":\"trace_end\",\"terminal_state\":\"Failed\"}",
        ).joinToString("\n")
        val events = AgentTraceRecorder.parseWithRunContext(raw)
        assertEquals(3, events.size)
        assertEquals("r1", events[1].optString("run_id"))
        assertEquals("s1", events[1].optString("session_id"))
        assertEquals("Failed", events[2].optString("terminal_state"))
    }

    @Test
    fun policyRejectsUnsafeNamesAndBoundsFileOps() {
        assertTrue(AgentTracePolicy.isSafeSessionId("session-123"))
        assertFalse(AgentTracePolicy.isSafeSessionId("../x"))
        assertFalse(AgentTracePolicy.isSafeSessionId("a/b"))
        assertFalse(AgentTracePolicy.isSafeSessionId(""))
        assertFalse(AgentTracePolicy.isSafeSessionId(".."))

        assertTrue(AgentTracePolicy.isSafeTraceId("agent-20260101-120000-123"))
        assertFalse(AgentTracePolicy.isSafeTraceId("../../etc/passwd"))
        assertFalse(AgentTracePolicy.isSafeTraceId("agent/x"))
        assertFalse(AgentTracePolicy.isSafeTraceId(""))

        assertEquals(0, AgentTracePolicy.pruneCount(0, 20))
        assertEquals(0, AgentTracePolicy.pruneCount(19, 20))
        assertEquals(1, AgentTracePolicy.pruneCount(20, 20))
        assertEquals(3, AgentTracePolicy.pruneCount(22, 20))
        assertEquals(0, AgentTracePolicy.pruneCount(5, 0))

        assertFalse(AgentTracePolicy.wouldExceedFileCap(0, 100, 1000))
        assertTrue(AgentTracePolicy.wouldExceedFileCap(950, 100, 1000))
        assertEquals(0, AgentTracePolicy.readLimit(0))
        assertEquals(123, AgentTracePolicy.readLimit(123, 1000))
        assertEquals(1000, AgentTracePolicy.readLimit(5000, 1000))
    }

    @Test
    fun readModelBuildsSummaryAndGaps() {
        val raw = listOf(
            "{\"type\":\"trace_start\",\"run_id\":\"r1\",\"session_id\":\"s1\",\"provider\":\"OpenAIProvider\",\"prompt_preview\":\"hi\"}",
            "{\"type\":\"turn_start\",\"turn\":0}",
            "{\"type\":\"tool_call\",\"tool\":\"shell_execute\",\"args\":\"{}\"}",
            "{\"type\":\"tool_result\",\"tool\":\"shell_execute\",\"success\":false,\"duration_ms\":5}",
            "{\"type\":\"trace_end\",\"terminal_state\":\"Cancelled\",\"terminal_reason\":\"user_cancelled\",\"duration_ms\":1200,\"error\":\"stop\"}",
        ).joinToString("\n")
        val detail = AgentTraceReader.read("t1", "s1", "/tmp/x.jsonl", 500, 1L, raw)
        val s = detail.summary
        assertEquals("OpenAIProvider", s.provider)
        assertEquals("hi", s.promptPreview)
        assertEquals("Cancelled", s.terminalState)
        assertEquals("user_cancelled", s.terminalReason)
        assertEquals(1200L, s.durationMs)
        assertEquals(1, s.turns)
        assertEquals(1, s.toolCalls)
        assertEquals(1, s.toolFailures)
        assertEquals("stop", s.error)
        assertEquals(5, s.eventCount)
        assertTrue(detail.evidenceGaps.isEmpty())
        assertNotNull(AgentTraceReader.eventLine(detail.events[2]))
        assertTrue(AgentTraceReader.eventLine(detail.events[2]).startsWith("→ shell_execute"))
        assertTrue(AgentTraceReader.eventLine(detail.events[4]).contains("取消"))
    }

    @Test
    fun readModelReportsMissingEndAndLegacyTerminal() {
        val noEnd = AgentTraceReader.read("t", "s", "/x", 1, 1, "{\"type\":\"trace_start\",\"run_id\":\"r\"}")
        assertEquals("", noEnd.summary.terminalState)
        assertTrue(noEnd.evidenceGaps.any { it.contains("trace_end") })
        val legacy = AgentTraceReader.read(
            "t", "s", "/x", 1, 1,
            "{\"type\":\"trace_start\",\"session\":\"s\"}\n{\"type\":\"trace_end\",\"normal_exit\":false,\"duration_ms\":1}",
        )
        assertEquals("Failed", legacy.summary.terminalState)
        assertEquals("失败", AgentTracePolicy.terminalLabel("Failed"))
        assertEquals("未收尾（可能是进行中或崩溃）", AgentTracePolicy.terminalLabel(""))
        assertEquals("正常完成", AgentTracePolicy.terminalReasonLabel("completed_normally"))
    }
}
