package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion] Pure JVM tests for the automation runner policy — DECLARED
 * ONLY, not run this round. They pin which triggers are live, the cooldown,
 * the daily caps, the day rollover and the state sanitising.
 */
class AutomationExecutionPolicyTest {

    private val day = "2026-12-24"
    private val t0 = 1_797_000_000_000L

    private fun rule(
        id: String,
        name: String,
        trigger: AutomationTrigger,
        param: String = "",
        enabled: Boolean = true,
        actionType: AutomationActionType = AutomationActionType.LOG,
    ) = AutomationRule(
        id = id,
        name = name,
        trigger = trigger,
        param = param,
        actionNote = "note",
        actionType = actionType,
        enabled = enabled,
    )

    private fun event(trigger: AutomationTrigger, value: String = "") =
        AutomationEventSimulator.SimulatedEvent(trigger, value)

    @Test
    fun everyTriggerKindIsLiveInThisBuild() {
        assertEquals(AutomationTrigger.entries.toSet(), AutomationExecutionPolicy.LIVE_TRIGGERS)
    }

    @Test
    fun wifiRuleFiresForItsExactSsidOnly() {
        val rules = listOf(rule("w", "home-wifi", AutomationTrigger.WIFI, "GL-MT3000-5G"))
        val hit = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.WIFI, "GL-MT3000-5G"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertEquals(listOf("w"), hit.fire.map { it.id })
        val miss = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.WIFI, "OtherNet"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertTrue(miss.fire.isEmpty())
    }

    @Test
    fun timeRuleFiresForItsExactMinuteOnly() {
        val rules = listOf(rule("t", "morning", AutomationTrigger.TIME, "07:30"))
        val hit = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.TIME, "07:30"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertEquals(listOf("t"), hit.fire.map { it.id })
        val miss = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.TIME, "07:31"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertTrue(miss.fire.isEmpty())
    }

    @Test
    fun chargingRuleFiresAndRecordsOneCount() {
        val rules = listOf(rule("1", "plugged", AutomationTrigger.CHARGING))
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertEquals(listOf("1"), plan.fire.map { it.id })
        assertEquals(1, plan.state.total)
        assertEquals(1, plan.state.perRule["1"])
        assertEquals(t0, plan.state.lastFiredMs["1"])
        assertEquals(day, plan.state.dayKey)
    }

    @Test
    fun batteryLevelMatchesExactNumberOnly() {
        val rules = listOf(rule("b", "fifty", AutomationTrigger.BATTERY_LEVEL, "50"))
        val miss = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.BATTERY_LEVEL, "51"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertTrue(miss.fire.isEmpty())
        val hit = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.BATTERY_LEVEL, "50"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertEquals(listOf("b"), hit.fire.map { it.id })
    }

    @Test
    fun screenRuleMatchesOnAndOff() {
        val rules = listOf(rule("s", "off", AutomationTrigger.SCREEN, "off"))
        val on = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.SCREEN, "on"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertTrue(on.fire.isEmpty())
        val off = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.SCREEN, "off"),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertEquals(listOf("s"), off.fire.map { it.id })
    }

    @Test
    fun disabledRuleDoesNotFireOrCount() {
        val rules = listOf(rule("1", "off-rule", AutomationTrigger.CHARGING, enabled = false))
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        assertTrue(plan.fire.isEmpty())
        assertEquals(0, plan.state.total)
    }

    @Test
    fun secondEventInsideCooldownIsSkippedThenFiresAfterIt() {
        val rules = listOf(rule("1", "plugged", AutomationTrigger.CHARGING))
        val first = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            AutomationExecutionPolicy.State(),
            t0,
            day,
        )
        val inside = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            first.state,
            t0 + AutomationExecutionPolicy.COOLDOWN_MS - 1,
            day,
        )
        assertTrue(inside.fire.isEmpty())
        assertEquals(1, inside.skipped.size)
        assertEquals(AutomationExecutionPolicy.SkipReason.COOLDOWN, inside.skipped[0].reason)
        assertEquals(1, inside.state.total)
        val after = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            inside.state,
            t0 + AutomationExecutionPolicy.COOLDOWN_MS,
            day,
        )
        assertEquals(listOf("1"), after.fire.map { it.id })
        assertEquals(2, after.state.total)
    }

    @Test
    fun ruleDailyLimitIsTwenty() {
        val rules = listOf(rule("1", "plugged", AutomationTrigger.CHARGING))
        val full = AutomationExecutionPolicy.State(
            dayKey = day,
            perRule = mapOf("1" to AutomationExecutionPolicy.MAX_PER_RULE_PER_DAY),
            total = 20,
        )
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            full,
            t0,
            day,
        )
        assertTrue(plan.fire.isEmpty())
        assertEquals(AutomationExecutionPolicy.SkipReason.RULE_DAILY_LIMIT, plan.skipped[0].reason)
    }

    @Test
    fun totalDailyLimitStopsEveryRule() {
        val rules = listOf(rule("1", "a", AutomationTrigger.CHARGING))
        val full = AutomationExecutionPolicy.State(
            dayKey = day,
            perRule = emptyMap(),
            total = AutomationExecutionPolicy.MAX_TOTAL_PER_DAY,
        )
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            full,
            t0,
            day,
        )
        assertTrue(plan.fire.isEmpty())
        assertEquals(AutomationExecutionPolicy.SkipReason.TOTAL_DAILY_LIMIT, plan.skipped[0].reason)
    }

    @Test
    fun dayRolloverResetsCountsButKeepsLastFireTimeForCooldown() {
        val rules = listOf(rule("1", "plugged", AutomationTrigger.CHARGING))
        val yesterday = AutomationExecutionPolicy.State(
            dayKey = "2026-12-23",
            perRule = mapOf("1" to 20),
            total = 100,
            lastFiredMs = mapOf("1" to t0 - 10_000L),
        )
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            yesterday,
            t0,
            day,
        )
        // Still inside the 60 s cooldown carried over from the previous day.
        assertTrue(plan.fire.isEmpty())
        assertEquals(AutomationExecutionPolicy.SkipReason.COOLDOWN, plan.skipped[0].reason)
        assertEquals(day, plan.state.dayKey)
        // Counters were reset for the new day.
        assertEquals(0, plan.state.total)
        assertTrue(plan.state.perRule.isEmpty())

        val later = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            plan.state,
            t0 + AutomationExecutionPolicy.COOLDOWN_MS,
            day,
        )
        assertEquals(listOf("1"), later.fire.map { it.id })
        assertEquals(1, later.state.total)
    }

    @Test
    fun futureClockTimestampDoesNotBlockARule() {
        val rules = listOf(rule("1", "plugged", AutomationTrigger.CHARGING))
        val skewed = AutomationExecutionPolicy.State(
            dayKey = day,
            lastFiredMs = mapOf("1" to t0 + 10_000_000L),
        )
        val plan = AutomationExecutionPolicy.plan(
            rules,
            event(AutomationTrigger.CHARGING),
            skewed,
            t0,
            day,
        )
        assertEquals(listOf("1"), plan.fire.map { it.id })
        assertEquals(t0, plan.state.lastFiredMs["1"])
    }

    @Test
    fun sanitizeClampsCountersAndDropsBadEntries() {
        val dirty = AutomationExecutionPolicy.State(
            dayKey = "not-a-date",
            perRule = mapOf("ok" to 999, "" to 5, "bad" to -3),
            total = -50,
            lastFiredMs = mapOf("ok" to 123L, "zero" to 0L, "neg" to -1L),
        )
        val clean = AutomationExecutionPolicy.sanitize(dirty)
        assertEquals("", clean.dayKey)
        assertEquals(0, clean.total)
        assertEquals(AutomationExecutionPolicy.MAX_PER_RULE_PER_DAY, clean.perRule["ok"])
        assertEquals(0, clean.perRule["bad"])
        assertTrue(!clean.perRule.containsKey(""))
        assertEquals(mapOf("ok" to 123L), clean.lastFiredMs)
    }
}
