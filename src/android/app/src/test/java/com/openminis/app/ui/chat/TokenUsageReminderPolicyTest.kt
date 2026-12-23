package com.openminis.app.ui.chat

import com.openminis.app.data.TokenUsageReminderPrefs
import com.openminis.app.data.model.LLMUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / token-usage reminder] Pure-logic tests for the reminder
 * policy, the run meter and the per-run gate.
 *
 * These are JVM tests: nothing here touches Android, a database, a provider
 * or the clock. They were written in an environment where Kotlin/Gradle
 * could not be run, so they are DECLARED, not executed — see the fusion
 * notes for that boundary.
 */
class TokenUsageReminderPolicyTest {

    private fun usage(
        input: Int = 0,
        output: Int = 0,
        cacheRead: Int? = null,
        cacheWrite: Int? = null,
    ) = LLMUsage(
        inputTokens = input,
        outputTokens = output,
        cacheReadInputTokens = cacheRead,
        cacheCreationInputTokens = cacheWrite,
    )

    // ---- reportedTokens -------------------------------------------------

    @Test fun `reported tokens add input, cache and output like the usage page`() {
        assertEquals(0L, TokenUsageReminderPolicy.reportedTokens(null))
        assertEquals(0L, TokenUsageReminderPolicy.reportedTokens(usage()))
        assertEquals(120L, TokenUsageReminderPolicy.reportedTokens(usage(input = 100, output = 20)))
        // A cache-heavy turn must not be under-counted: the Usage page sums
        // input + cacheRead + cacheWrite + output, so must the notice.
        assertEquals(
            1_000L + 300L + 50L + 20L,
            TokenUsageReminderPolicy.reportedTokens(
                usage(input = 1_000, output = 20, cacheRead = 300, cacheWrite = 50),
            ),
        )
    }

    @Test fun `negative fields count as zero instead of reducing the total`() {
        assertEquals(
            10L,
            TokenUsageReminderPolicy.reportedTokens(usage(input = -500, output = 10, cacheRead = -1)),
        )
    }

    // ---- threshold ------------------------------------------------------

    @Test fun `zero and negatives mean off, oversized thresholds clamp`() {
        assertEquals(0, TokenUsageReminderPolicy.normalizeThreshold(0))
        assertEquals(0, TokenUsageReminderPolicy.normalizeThreshold(-1))
        assertEquals(200_000, TokenUsageReminderPolicy.normalizeThreshold(200_000))
        assertEquals(
            TokenUsageReminderPolicy.MAX_WARN_AT_TOKENS,
            TokenUsageReminderPolicy.normalizeThreshold(Int.MAX_VALUE),
        )
    }

    // ---- decide ---------------------------------------------------------

    @Test fun `threshold zero disables the reminder even when usage is huge`() {
        val d = TokenUsageReminderPolicy.decide(
            thresholdTokens = 0,
            runTokens = 5_000_000L,
            alreadyWarned = false,
            cancelled = false,
            failed = false,
        )
        assertNull(d.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.DISABLED, d.skip)
    }

    @Test fun `fires once at or above the threshold with the real figures`() {
        val at = TokenUsageReminderPolicy.decide(200_000, 200_000L, false, false, false)
        val r = requireNotNull(at.reminder)
        assertEquals(200_000L, r.runTokens)
        assertEquals(200, r.runThousands)
        assertEquals(200_000, r.thresholdTokens)
        assertEquals(200, r.thresholdThousands)

        val over = TokenUsageReminderPolicy.decide(200_000, 349_999L, false, false, false)
        assertEquals(349_999L, requireNotNull(over.reminder).runTokens)
        // Whole thousands, never rounded up into a figure that was not spent.
        assertEquals(349L, requireNotNull(over.reminder).runThousands)
    }

    @Test fun `stays silent below the threshold and when nothing was reported`() {
        val below = TokenUsageReminderPolicy.decide(200_000, 199_999L, false, false, false)
        assertNull(below.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.BELOW_THRESHOLD, below.skip)

        val none = TokenUsageReminderPolicy.decide(200_000, 0L, false, false, false)
        assertNull(none.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.NO_REPORTED_USAGE, none.skip)
    }

    @Test fun `a cancelled run never reminds, whatever it spent`() {
        val d = TokenUsageReminderPolicy.decide(200_000, 900_000L, false, cancelled = true, failed = false)
        assertNull(d.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.CANCELLED, d.skip)
    }

    @Test fun `a failed run never reminds and is not dressed up as success`() {
        val d = TokenUsageReminderPolicy.decide(200_000, 900_000L, false, cancelled = false, failed = true)
        assertNull(d.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.FAILED, d.skip)
    }

    @Test fun `already reminded suppresses a repeat even far above threshold`() {
        val d = TokenUsageReminderPolicy.decide(200_000, 9_000_000L, alreadyWarned = true, cancelled = false, failed = false)
        assertNull(d.reminder)
        assertEquals(TokenUsageReminderPolicy.Skip.ALREADY_REMINDED, d.skip)
    }

    // ---- meter ----------------------------------------------------------

    @Test fun `one attempt reporting input then output is counted once, not twice`() {
        val m = RunTokenUsageMeter()
        m.beginAttempt()
        // Anthropic: input on message_start, output later on message_delta.
        m.observeAttemptUsage(usage(input = 10_000, cacheRead = 2_000))
        assertEquals(12_000L, m.runTotal)
        m.observeAttemptUsage(usage(input = 10_000, cacheRead = 2_000, output = 500))
        assertEquals(12_500L, m.runTotal)
        m.observeAttemptUsage(usage(input = 10_000, cacheRead = 2_000, output = 500))
        assertEquals(12_500L, m.runTotal)
    }

    @Test fun `a retried request settles into the run total`() {
        val m = RunTokenUsageMeter()
        m.beginAttempt()
        m.observeAttemptUsage(usage(input = 100_000, output = 1_000))
        // Retry: a brand new request that also consumed tokens.
        m.beginAttempt()
        assertEquals(101_000L, m.runTotal)
        m.observeAttemptUsage(usage(input = 100_000, output = 2_000))
        assertEquals(203_000L, m.runTotal)
    }

    @Test fun `a silent attempt leaves the total untouched`() {
        val m = RunTokenUsageMeter()
        m.beginAttempt()
        m.observeAttemptUsage(usage(input = 500, output = 500))
        m.beginAttempt()
        m.observeAttemptUsage(null)
        m.observeAttemptUsage(usage())
        assertEquals(1_000L, m.runTotal)
        m.reset()
        assertEquals(0L, m.runTotal)
    }

    // ---- gate -----------------------------------------------------------

    @Test fun `gate reminds once per run and re-arms on the next run`() {
        val gate = TokenUsageReminderGate()
        gate.beginRun(200_000)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 150_000, output = 60_000))
        val first = gate.endRun(cancelled = false, failed = false)
        assertNotNull(first)
        assertTrue(gate.warnedThisRun)
        // The same run asked again (e.g. duplicate edge) stays silent.
        assertNull(gate.endRun(cancelled = false, failed = false))

        // Next run starts clean.
        gate.beginRun(200_000)
        assertFalse(gate.warnedThisRun)
        assertEquals(0L, gate.runTokens)
        assertNull(gate.endRun(cancelled = false, failed = false))
    }

    @Test fun `gate does not burn the latch on a run it stayed silent for`() {
        val gate = TokenUsageReminderGate()
        gate.beginRun(200_000)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 50_000))
        assertNull(gate.endRun(cancelled = false, failed = false))
        assertFalse(gate.warnedThisRun)
    }

    @Test fun `gate stays silent when the run was cancelled or failed`() {
        val gate = TokenUsageReminderGate()
        gate.beginRun(200_000)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 500_000))
        assertNull(gate.endRun(cancelled = true, failed = false))
        assertFalse(gate.warnedThisRun)

        gate.beginRun(200_000)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 500_000))
        assertNull(gate.endRun(cancelled = false, failed = true))
        assertFalse(gate.warnedThisRun)
    }

    @Test fun `gate honours off and a negative threshold through the same clamp`() {
        val gate = TokenUsageReminderGate()
        // A negative persisted value is the same as off, not "always remind".
        gate.beginRun(-5)
        assertEquals(0, gate.thresholdTokens)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 900_000))
        assertNull(gate.endRun(cancelled = false, failed = false))
        assertFalse(gate.warnedThisRun)

        // An oversized threshold clamps to the documented maximum.
        gate.beginRun(Int.MAX_VALUE)
        assertEquals(TokenUsageReminderPolicy.MAX_WARN_AT_TOKENS, gate.thresholdTokens)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 900_000))
        assertNull(gate.endRun(cancelled = false, failed = false))
    }

    @Test fun `discard drops the tally without deciding anything`() {
        val gate = TokenUsageReminderGate()
        gate.beginRun(200_000)
        gate.beginAttempt()
        gate.observeAttemptUsage(usage(input = 500_000))
        gate.discardRun()
        assertEquals(0L, gate.runTokens)
        assertFalse(gate.warnedThisRun)
    }

    // ---- prefs parsing (no Android calls in the parsed path) ------------

    @Test fun `settings field rejects junk and accepts off through the documented range`() {
        assertEquals(0, TokenUsageReminderPrefs.parseInput("0"))
        assertEquals(200_000, TokenUsageReminderPrefs.parseInput(" 200000 "))
        assertEquals(TokenUsageReminderPrefs.MAX_WARN_AT_TOKENS, TokenUsageReminderPrefs.parseInput("10000000"))
        assertNull(TokenUsageReminderPrefs.parseInput(""))
        assertNull(TokenUsageReminderPrefs.parseInput("abc"))
        assertNull(TokenUsageReminderPrefs.parseInput("-1"))
        assertNull(TokenUsageReminderPrefs.parseInput("10000001"))
        assertNull(TokenUsageReminderPrefs.parseInput("200000.5"))
        assertNull(TokenUsageReminderPrefs.parseInput("999999999999999999999"))
        assertEquals(200_000, TokenUsageReminderPrefs.DEFAULT_WARN_AT_TOKENS)
    }
}
