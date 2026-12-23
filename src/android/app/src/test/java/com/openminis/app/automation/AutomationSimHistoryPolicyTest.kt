package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra conditional automation] Pure JVM tests for the saved
 * simulation snapshot policy — DECLARED ONLY, not run this round. They pin the
 * bounds, the newest-first order and that a malformed event produces nothing.
 */
class AutomationSimHistoryPolicyTest {

    private fun rule(
        id: String,
        name: String,
        trigger: AutomationTrigger,
        param: String = "",
        enabled: Boolean = true,
        actionNote: String = "note",
    ) = AutomationRule(
        id = id,
        name = name,
        trigger = trigger,
        param = param,
        actionNote = actionNote,
        enabled = enabled,
    )

    @Test
    fun snapshotIsNullWhenTheSimulatedEventItselfIsMalformed() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule("1", "morning", AutomationTrigger.TIME, "08:00")),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.BATTERY_LEVEL, "999"),
        )
        assertNotNull(preview.problem)
        assertNull(AutomationSimHistoryPolicy.snapshot(preview, 1_000L))
    }

    @Test
    fun snapshotKeepsCountsAndVerdictRowsInInputOrder() {
        val rules = listOf(
            rule("1", "morning", AutomationTrigger.TIME, "08:00", enabled = true),
            rule("2", "night", AutomationTrigger.TIME, "23:00", enabled = true),
            rule("3", "wifi-home", AutomationTrigger.WIFI, "Home", enabled = true),
        )
        val preview = AutomationEventSimulator.preview(
            rules,
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, " 08:00 "),
        )
        val record = AutomationSimHistoryPolicy.snapshot(preview, 5_000L)
        assertNotNull(record)
        record!!
        assertEquals(5_000L, record.savedAtMs)
        assertEquals(AutomationTrigger.TIME, record.trigger)
        assertEquals("08:00", record.value)
        assertEquals(3, record.totalRules)
        assertEquals(1, record.matchedRules)
        assertEquals(listOf("morning", "night", "wifi-home"), record.rows.map { it.name })
        assertEquals(AutomationEventSimulator.Reason.MATCH, record.rows[0].reason)
        assertEquals(AutomationEventSimulator.Reason.VALUE_DIFFERS, record.rows[1].reason)
        assertEquals(AutomationEventSimulator.Reason.TRIGGER_DIFFERS, record.rows[2].reason)
    }

    @Test
    fun snapshotCapsTheKeptVerdictRowsButKeepsTheRealTotals() {
        val rules = (1..20).map { rule("id$it", "rule-$it", AutomationTrigger.TIME, "08:00") }
        val preview = AutomationEventSimulator.preview(
            rules,
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "08:00"),
        )
        val record = AutomationSimHistoryPolicy.snapshot(preview, 10L)!!
        assertEquals(20, record.totalRules)
        assertEquals(20, record.matchedRules)
        assertEquals(AutomationSimHistoryPolicy.MAX_ROWS, record.rows.size)
        assertTrue(record.rows.size < record.totalRules)
    }

    @Test
    fun blankRuleNameFallsBackToTheUnnamedLabel() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule("1", "   ", AutomationTrigger.CHARGING)),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.CHARGING),
        )
        val record = AutomationSimHistoryPolicy.snapshot(preview, 1L)!!
        assertEquals(AutomationSimHistoryPolicy.UNNAMED, record.rows[0].name)
        // A blank name fails validation, so the verdict is the invalid/off one.
        assertTrue(record.rows[0].reason != AutomationEventSimulator.Reason.MATCH)
    }

    @Test
    fun sanitizeClampsLongNamesAndCounts() {
        val longName = "n".repeat(120)
        val dirty = AutomationSimHistoryPolicy.Record(
            savedAtMs = AutomationSimHistoryPolicy.MAX_TIMESTAMP_MS + 99L,
            trigger = AutomationTrigger.WIFI,
            value = "  Home  ",
            totalRules = 2,
            matchedRules = 9,
            rows = listOf(
                AutomationSimHistoryPolicy.Row(longName, AutomationEventSimulator.Reason.MATCH),
                AutomationSimHistoryPolicy.Row("second", AutomationEventSimulator.Reason.RULE_DISABLED),
                AutomationSimHistoryPolicy.Row("third", AutomationEventSimulator.Reason.RULE_DISABLED),
            ),
        )
        val safe = AutomationSimHistoryPolicy.sanitize(dirty)!!
        assertEquals(AutomationSimHistoryPolicy.MAX_TIMESTAMP_MS, safe.savedAtMs)
        assertEquals("Home", safe.value)
        assertEquals(2, safe.matchedRules)
        // Rows are capped by the declared total, and the long name is cut.
        assertEquals(2, safe.rows.size)
        assertEquals(AutomationSimHistoryPolicy.MAX_NAME_CHARS, safe.rows[0].name.length)
        assertTrue(safe.rows[0].name.endsWith("…"))
    }

    @Test
    fun sanitizeDropsNegativeCountsAndCapsThemToTheRuleLimit() {
        val record = AutomationSimHistoryPolicy.Record(
            savedAtMs = -5L,
            trigger = AutomationTrigger.TIME,
            totalRules = 9_999,
            matchedRules = -3,
            rows = emptyList(),
        )
        val safe = AutomationSimHistoryPolicy.sanitize(record)!!
        assertEquals(0L, safe.savedAtMs)
        assertEquals(AutomationRulePolicy.MAX_RULES, safe.totalRules)
        assertEquals(0, safe.matchedRules)
        assertTrue(safe.rows.isEmpty())
    }

    @Test
    fun appendKeepsNewestFirstAndCapsTheList() {
        var list = emptyList<AutomationSimHistoryPolicy.Record>()
        for (i in 1..8) {
            list = AutomationSimHistoryPolicy.append(
                list,
                AutomationSimHistoryPolicy.Record(savedAtMs = i.toLong(), trigger = AutomationTrigger.CHARGING),
            )
        }
        assertEquals(AutomationSimHistoryPolicy.MAX_RECORDS, list.size)
        assertEquals(8L, list.first().savedAtMs)
        assertEquals(4L, list.last().savedAtMs)
        assertTrue(list.zipWithNext().all { (a, b) -> a.savedAtMs > b.savedAtMs })
    }

    @Test
    fun appendIgnoresANullRecord() {
        val existing = listOf(
            AutomationSimHistoryPolicy.Record(savedAtMs = 7L, trigger = AutomationTrigger.TIME, totalRules = 0),
        )
        val next = AutomationSimHistoryPolicy.append(existing, null)
        assertEquals(1, next.size)
        assertEquals(7L, next.first().savedAtMs)
    }

    @Test
    fun reasonNamesRoundTrip() {
        for (reason in AutomationEventSimulator.Reason.entries) {
            val name = AutomationSimHistoryPolicy.reasonName(reason)
            assertEquals(reason, AutomationSimHistoryPolicy.reasonFromName(name))
            assertEquals(reason, AutomationSimHistoryPolicy.reasonFromName(" $name "))
        }
        assertNull(AutomationSimHistoryPolicy.reasonFromName("NOT_A_REASON"))
        assertNull(AutomationSimHistoryPolicy.reasonFromName(null))
    }

    @Test
    fun snapshotValueIsTrimmedAndBounded() {
        val preview = AutomationEventSimulator.preview(
            emptyList(),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.WIFI, "  " + "A".repeat(60) + "  "),
        )
        val record = AutomationSimHistoryPolicy.snapshot(preview, 3L)!!
        assertTrue(record.value.length <= AutomationSimHistoryPolicy.MAX_VALUE_CHARS)
        assertTrue(!record.value.startsWith(" "))
        assertEquals(0, record.totalRules)
        assertEquals(0, record.matchedRules)
        assertTrue(record.rows.isEmpty())
    }
}
