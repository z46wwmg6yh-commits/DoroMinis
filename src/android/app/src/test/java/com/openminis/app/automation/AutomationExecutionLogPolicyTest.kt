package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion] Pure JVM tests for the automation run-history policy —
 * DECLARED ONLY, not run this round.
 */
class AutomationExecutionLogPolicyTest {

    private fun rule(
        id: String = "1",
        name: String = "Plugged in",
        note: String = "note",
        action: AutomationActionType = AutomationActionType.LOG,
    ) = AutomationRule(
        id = id,
        name = name,
        trigger = AutomationTrigger.CHARGING,
        param = "",
        actionNote = note,
        actionType = action,
        enabled = true,
    )

    @Test
    fun recordKeepsRuleFieldsAndOutcome() {
        val rec = AutomationExecutionLogPolicy.record(
            rule(),
            "",
            AutomationExecutionLogPolicy.Outcome.LOGGED,
            1_000L,
        )
        assertEquals("1", rec.ruleId)
        assertEquals("Plugged in", rec.ruleName)
        assertEquals(AutomationTrigger.CHARGING, rec.trigger)
        assertEquals(AutomationActionType.LOG, rec.action)
        assertEquals(AutomationExecutionLogPolicy.Outcome.LOGGED, rec.outcome)
        assertEquals(1_000L, rec.atMs)
    }

    @Test
    fun clipRemovesControlCharsAndTruncatesWithEllipsis() {
        val cleaned = AutomationExecutionLogPolicy.clip("a\nb\tc", 40)
        assertEquals("a b c", cleaned)
        val long = AutomationExecutionLogPolicy.clip("x".repeat(200), 10)
        assertEquals(10, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun blankRuleNameFallsBackToUnnamed() {
        val rec = AutomationExecutionLogPolicy.record(
            rule(name = "   "),
            "",
            AutomationExecutionLogPolicy.Outcome.LOGGED,
            1_000L,
        )
        assertEquals(AutomationExecutionLogPolicy.UNNAMED, rec.ruleName)
    }

    @Test
    fun appendPutsNewestFirstAndCapsAtTwenty() {
        val base = AutomationExecutionLogPolicy.record(
            rule(id = "0"),
            "",
            AutomationExecutionLogPolicy.Outcome.LOGGED,
            1L,
        )
        var list = emptyList<AutomationExecutionLogPolicy.Record>()
        for (i in 1..30) {
            val r = AutomationExecutionLogPolicy.record(
                rule(id = i.toString()),
                "",
                AutomationExecutionLogPolicy.Outcome.LOGGED,
                i.toLong(),
            )
            list = AutomationExecutionLogPolicy.append(list, r)
        }
        assertEquals(AutomationExecutionLogPolicy.MAX_RECORDS, list.size)
        assertEquals("30", list.first().ruleId)
        assertEquals("11", list.last().ruleId)
        assertTrue(list.none { it.ruleId == "0" })
        assertEquals(20, AutomationExecutionLogPolicy.append(list, base).size)
    }

    @Test
    fun sanitizeDropsBrokenRecordsAndClampsText() {
        val badId = AutomationExecutionLogPolicy.Record(
            atMs = 1_000L,
            ruleId = " ",
            ruleName = "x",
            trigger = AutomationTrigger.CHARGING,
            eventValue = "",
            action = AutomationActionType.LOG,
            note = "",
            outcome = AutomationExecutionLogPolicy.Outcome.LOGGED,
        )
        assertNull(AutomationExecutionLogPolicy.sanitize(badId))
        val badTime = badId.copy(ruleId = "1", atMs = 0L)
        assertNull(AutomationExecutionLogPolicy.sanitize(badTime))
        val longNote = AutomationExecutionLogPolicy.Record(
            atMs = 1_000L,
            ruleId = "1",
            ruleName = "n".repeat(99),
            trigger = AutomationTrigger.SCREEN,
            eventValue = "on",
            action = AutomationActionType.NOTIFY,
            note = "z".repeat(500),
            outcome = AutomationExecutionLogPolicy.Outcome.NOTIFIED,
        )
        val clean = AutomationExecutionLogPolicy.sanitize(longNote)!!
        assertTrue(clean.ruleName.length <= AutomationExecutionLogPolicy.MAX_NAME_CHARS)
        assertTrue(clean.note.length <= AutomationExecutionLogPolicy.MAX_NOTE_CHARS)
    }

    @Test
    fun outcomeWireRoundTripAndUnknownIsNull() {
        for (o in AutomationExecutionLogPolicy.Outcome.entries) {
            assertEquals(o, AutomationExecutionLogPolicy.Outcome.parse(o.wire))
        }
        assertNull(AutomationExecutionLogPolicy.Outcome.parse("bogus"))
        assertNull(AutomationExecutionLogPolicy.Outcome.parse(null))
    }

    @Test
    fun actionTypeParseFallsBackToLog() {
        assertEquals(AutomationActionType.NOTIFY, AutomationActionType.parse("NOTIFY"))
        assertEquals(AutomationActionType.LOG, AutomationActionType.parse("log"))
        assertEquals(AutomationActionType.LOG, AutomationActionType.parse("unknown"))
        assertEquals(AutomationActionType.LOG, AutomationActionType.parse(null))
    }
}
