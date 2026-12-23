package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * [Doro fusion / automation runner v2] Pure JVM tests for the daily-time
 * arithmetic — DECLARED ONLY, not run this round. All timestamps use UTC so
 * the expected values do not depend on the machine's zone.
 */
class AutomationTimePolicyTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        Calendar.getInstance(utc).apply {
            clear()
            set(y, mo - 1, d, h, mi, 0)
        }.timeInMillis

    private fun rule(id: String, hhmm: String, enabled: Boolean = true) = AutomationRule(
        id = id,
        name = "r-$id",
        trigger = AutomationTrigger.TIME,
        param = hhmm,
        actionNote = "note",
        enabled = enabled,
    )

    @Test
    fun parseMinutesAcceptsCanonicalTimeOnly() {
        assertEquals(0, AutomationTimePolicy.parseMinutes("00:00"))
        assertEquals(450, AutomationTimePolicy.parseMinutes("07:30"))
        assertEquals(1439, AutomationTimePolicy.parseMinutes("23:59"))
        assertNull(AutomationTimePolicy.parseMinutes("24:00"))
        assertNull(AutomationTimePolicy.parseMinutes("7:30"))
        assertNull(AutomationTimePolicy.parseMinutes(""))
        assertNull(AutomationTimePolicy.parseMinutes("07:60"))
    }

    @Test
    fun nextOccurrenceIsLaterTodayWhenAhead() {
        val now = at(2026, 12, 24, 7, 0)
        assertEquals(at(2026, 12, 24, 7, 30), AutomationTimePolicy.nextOccurrence(now, "07:30", utc))
    }

    @Test
    fun nextOccurrenceRollsToTomorrowWhenPassedOrEqual() {
        val passed = at(2026, 12, 24, 7, 31)
        assertEquals(at(2026, 12, 25, 7, 30), AutomationTimePolicy.nextOccurrence(passed, "07:30", utc))
        val exact = at(2026, 12, 24, 7, 30)
        assertEquals(at(2026, 12, 25, 7, 30), AutomationTimePolicy.nextOccurrence(exact, "07:30", utc))
    }

    @Test
    fun latestOccurrenceIsTodayOrYesterday() {
        val now = at(2026, 12, 24, 23, 59)
        assertEquals(at(2026, 12, 24, 23, 59), AutomationTimePolicy.latestOccurrence(now, "23:59", utc))
        val early = at(2026, 12, 24, 0, 1)
        assertEquals(at(2026, 12, 23, 23, 59), AutomationTimePolicy.latestOccurrence(early, "23:59", utc))
    }

    @Test
    fun nextAlarmPicksEarliestEnabledValidTimeRuleOnly() {
        val now = at(2026, 12, 24, 7, 0)
        val rules = listOf(
            rule("a", "09:00"),
            rule("b", "07:30"),
            rule("c", "06:00", enabled = false),
            rule("d", "bad"),
            AutomationRule(id = "e", name = "charge", trigger = AutomationTrigger.CHARGING),
        )
        assertEquals(at(2026, 12, 24, 7, 30), AutomationTimePolicy.nextAlarm(rules, now, utc))
        assertNull(AutomationTimePolicy.nextAlarm(emptyList(), now, utc))
    }

    @Test
    fun dueParamsReturnsRulesWhoseOccurrenceIsAfterLastCheck() {
        val lastCheck = at(2026, 12, 24, 7, 0)
        val now = at(2026, 12, 24, 7, 34) // alarm arrived 4 minutes late
        val rules = listOf(
            rule("a", "07:30"),
            rule("b", "09:00"),
            rule("c", "07:30", enabled = false),
            rule("d", "07:30"),
        )
        assertEquals(listOf("07:30"), AutomationTimePolicy.dueParams(rules, lastCheck, now, utc))
    }

    @Test
    fun dueParamsEmptyBeforeLastCheckGapOrWithoutLastCheck() {
        val rules = listOf(rule("a", "07:30"))
        assertEquals(emptyList<String>(), AutomationTimePolicy.dueParams(rules, 0L, at(2026, 12, 24, 7, 31), utc))
        val last = at(2026, 12, 24, 7, 31)
        assertEquals(emptyList<String>(), AutomationTimePolicy.dueParams(rules, last, last, utc))
        assertEquals(emptyList<String>(), AutomationTimePolicy.dueParams(rules, last, at(2026, 12, 24, 7, 35), utc))
    }

    @Test
    fun aLateAlarmStillCountsTheWaitAcrossMidnight() {
        // Alarm for 23:59 scheduled on the 24th; fires at 00:03 next day.
        val lastCheck = at(2026, 12, 24, 23, 50)
        val now = at(2026, 12, 25, 0, 3)
        val rules = listOf(rule("midnight", "23:59"))
        val due = AutomationTimePolicy.dueParams(rules, lastCheck, now, utc)
        assertTrue(due.contains("23:59"))
    }
}
