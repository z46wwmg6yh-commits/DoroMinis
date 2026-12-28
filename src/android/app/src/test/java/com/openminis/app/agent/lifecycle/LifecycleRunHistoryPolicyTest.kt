package com.openminis.app.agent.lifecycle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka lifecycle hooks] Pure JVM tests for the read-only
 * manual-run list policy — DECLARED ONLY, not run this round. They pin that
 * only the status head line is kept, never the output body, and that no new
 * event can sneak into the recorded wire list.
 */
class LifecycleRunHistoryPolicyTest {

    @Test
    fun outcomeSummaryKeepsOnlyTheFirstLine() {
        val raw = "exit 0 in 12ms\nSECRET-OUTPUT-LINE\nanother line"
        val summary = LifecycleRunHistoryPolicy.outcomeSummary(raw)
        assertEquals("exit 0 in 12ms", summary)
        assertFalse(summary.contains("SECRET"))
    }

    @Test
    fun outcomeSummaryHandlesNullAndBlank() {
        assertEquals("", LifecycleRunHistoryPolicy.outcomeSummary(null))
        assertEquals("", LifecycleRunHistoryPolicy.outcomeSummary(""))
        assertEquals("", LifecycleRunHistoryPolicy.outcomeSummary("   \n  more"))
    }

    @Test
    fun outcomeSummaryDropsControlCharactersAndBoundsTheLine() {
        val noisy = "exit 1 \u0007in 3ms" + "x".repeat(200)
        val summary = LifecycleRunHistoryPolicy.outcomeSummary(noisy)
        assertFalse(summary.any { it.code < 0x20 && it != '\n' && it != '\t' })
        assertTrue(summary.length <= LifecycleRunHistoryPolicy.MAX_OUTCOME_CHARS + 1)
        assertTrue(summary.endsWith("…"))
    }

    @Test
    fun recordOnlyAcceptsTheKnownEvents() {
        assertEquals("start", LifecycleRunHistoryPolicy.record(LifecycleHookPolicy.Event.START, 5L, "x").eventWire)
        assertEquals("end", LifecycleRunHistoryPolicy.record(LifecycleHookPolicy.Event.END, 5L, "x").eventWire)
        // [Doro fusion] RESPONSE joined the event set (per-reply hook).
        assertEquals("response", LifecycleRunHistoryPolicy.record(LifecycleHookPolicy.Event.RESPONSE, 5L, "x").eventWire)
        assertTrue(LifecycleRunHistoryPolicy.validEvent("start"))
        assertTrue(LifecycleRunHistoryPolicy.validEvent("end"))
        assertTrue(LifecycleRunHistoryPolicy.validEvent("response"))
        assertFalse(LifecycleRunHistoryPolicy.validEvent("chat"))
        assertFalse(LifecycleRunHistoryPolicy.validEvent(""))
        assertFalse(LifecycleRunHistoryPolicy.validEvent(null))
    }

    @Test
    fun sanitizeDropsAnUnknownEventAndClampsTheTimestamp() {
        assertNull(LifecycleRunHistoryPolicy.sanitize(null))
        assertNull(
            LifecycleRunHistoryPolicy.sanitize(
                LifecycleRunHistoryPolicy.Run(eventWire = "bogus", atMs = 1L, outcome = "x"),
            ),
        )
        val safe = LifecycleRunHistoryPolicy.sanitize(
            LifecycleRunHistoryPolicy.Run(
                eventWire = " start ",
                atMs = LifecycleRunHistoryPolicy.MAX_TIMESTAMP_MS + 10L,
                outcome = "exit 0 in 1ms\nbody",
            ),
        )!!
        assertEquals("start", safe.eventWire)
        assertEquals(LifecycleRunHistoryPolicy.MAX_TIMESTAMP_MS, safe.atMs)
        assertEquals("exit 0 in 1ms", safe.outcome)
    }

    @Test
    fun appendKeepsNewestFirstAndCapsAtTheLimit() {
        var list = emptyList<LifecycleRunHistoryPolicy.Run>()
        for (i in 1..14) {
            list = LifecycleRunHistoryPolicy.append(
                list,
                LifecycleRunHistoryPolicy.Run(eventWire = "start", atMs = i.toLong(), outcome = "exit 0 in 1ms"),
            )
        }
        assertEquals(LifecycleRunHistoryPolicy.MAX_RECORDS, list.size)
        assertEquals(14L, list.first().atMs)
        assertEquals(5L, list.last().atMs)
        assertTrue(list.zipWithNext().all { (a, b) -> a.atMs > b.atMs })
    }

    @Test
    fun appendIgnoresAnUnusableRun() {
        val existing = listOf(
            LifecycleRunHistoryPolicy.Run(eventWire = "end", atMs = 3L, outcome = "exit 0 in 1ms"),
        )
        val next = LifecycleRunHistoryPolicy.append(
            existing,
            LifecycleRunHistoryPolicy.Run(eventWire = "bogus", atMs = 9L, outcome = "nope"),
        )
        assertEquals(existing, next)
    }

    @Test
    fun appendOfNullRecordStillBoundsTheExistingList() {
        val existing = (1..20).map {
            LifecycleRunHistoryPolicy.Run(eventWire = "start", atMs = it.toLong(), outcome = "exit 0 in 1ms")
        }
        val next = LifecycleRunHistoryPolicy.append(existing, null)
        assertEquals(LifecycleRunHistoryPolicy.MAX_RECORDS, next.size)
    }
}
