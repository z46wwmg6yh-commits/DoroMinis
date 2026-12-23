package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra conditional automation] Pure JVM tests for the local
 * simulation preview — DECLARED ONLY, not run this round. They pin that the
 * preview is a pure comparison: it never reports a match for a disabled,
 * invalid or differently-valued rule, and a malformed event yields a problem
 * instead of guesses.
 */
class AutomationEventSimulatorTest {

    private fun rule(
        id: String = "r1",
        name: String = "Wake",
        trigger: AutomationTrigger = AutomationTrigger.TIME,
        param: String = "07:30",
        enabled: Boolean = true,
    ) = AutomationRule(id = id, name = name, trigger = trigger, param = param, enabled = enabled)

    @Test
    fun enabledTimeRuleMatchesSameClock() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule()),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "07:30"),
        )
        assertNull(preview.problem)
        assertEquals(1, preview.matched.size)
        assertEquals(AutomationEventSimulator.Reason.MATCH, preview.rows.single().reason)
    }

    @Test
    fun disabledRuleNeverMatches() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule(enabled = false)),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "07:30"),
        )
        assertEquals(AutomationEventSimulator.Reason.RULE_DISABLED, preview.rows.single().reason)
        assertTrue(preview.matched.isEmpty())
    }

    @Test
    fun differentTriggerKindAndDifferentValueAreDistinguished() {
        val rules = listOf(
            rule(id = "a", name = "Wifi", trigger = AutomationTrigger.WIFI, param = "home"),
            rule(id = "b", name = "Wake2", trigger = AutomationTrigger.TIME, param = "08:00"),
        )
        val preview = AutomationEventSimulator.preview(
            rules,
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "07:30"),
        )
        assertEquals(AutomationEventSimulator.Reason.TRIGGER_DIFFERS, preview.rows[0].reason)
        assertEquals(AutomationEventSimulator.Reason.VALUE_DIFFERS, preview.rows[1].reason)
        assertTrue(preview.matched.isEmpty())
    }

    @Test
    fun invalidStoredRuleIsReportedNotMatched() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule(param = "24:00")),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "07:30"),
        )
        assertEquals(AutomationEventSimulator.Reason.RULE_INVALID, preview.rows.single().reason)
    }

    @Test
    fun malformedEventIsRejectedBeforeComparing() {
        val bad = AutomationEventSimulator.preview(
            listOf(rule()),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "7:30"),
        )
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_TIME, bad.problem)
        assertTrue(bad.rows.isEmpty())

        val unexpected = AutomationEventSimulator.preview(
            listOf(rule(trigger = AutomationTrigger.CHARGING, param = "")),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.CHARGING, "yes"),
        )
        assertEquals(AutomationRulePolicy.Error.PARAM_UNEXPECTED, unexpected.problem)

        val tooLong = AutomationEventSimulator.validateEvent(
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.WIFI, "x".repeat(70)),
        )
        assertNotNull(tooLong)
    }

    @Test
    fun chargingMatchesWithNoValue() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule(trigger = AutomationTrigger.CHARGING, param = "")),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.CHARGING, ""),
        )
        assertEquals(AutomationEventSimulator.Reason.MATCH, preview.rows.single().reason)
    }

    @Test
    fun batteryValueIsExactNotAThreshold() {
        val rules = listOf(rule(trigger = AutomationTrigger.BATTERY_LEVEL, param = "20"))
        assertEquals(
            AutomationEventSimulator.Reason.MATCH,
            AutomationEventSimulator.preview(
                rules,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.BATTERY_LEVEL, "20"),
            ).rows.single().reason,
        )
        assertEquals(
            AutomationEventSimulator.Reason.VALUE_DIFFERS,
            AutomationEventSimulator.preview(
                rules,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.BATTERY_LEVEL, "15"),
            ).rows.single().reason,
        )
    }

    @Test
    fun screenIsCaseInsensitiveAndNotificationIsContainment() {
        val screen = listOf(rule(trigger = AutomationTrigger.SCREEN, param = "on"))
        assertEquals(
            AutomationEventSimulator.Reason.MATCH,
            AutomationEventSimulator.preview(
                screen,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.SCREEN, "ON"),
            ).rows.single().reason,
        )
        val notification = listOf(rule(trigger = AutomationTrigger.NOTIFICATION, param = "bank"))
        assertEquals(
            AutomationEventSimulator.Reason.MATCH,
            AutomationEventSimulator.preview(
                notification,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.NOTIFICATION, "Bank alert arrived"),
            ).rows.single().reason,
        )
        assertEquals(
            AutomationEventSimulator.Reason.VALUE_DIFFERS,
            AutomationEventSimulator.preview(
                notification,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.NOTIFICATION, "Weather update"),
            ).rows.single().reason,
        )
    }

    @Test
    fun foregroundAppIsExactAndWifiIsCaseSensitive() {
        val app = listOf(rule(trigger = AutomationTrigger.FOREGROUND_APP, param = "com.example.app"))
        assertEquals(
            AutomationEventSimulator.Reason.MATCH,
            AutomationEventSimulator.preview(
                app,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.FOREGROUND_APP, "com.example.app"),
            ).rows.single().reason,
        )
        val wifi = listOf(rule(trigger = AutomationTrigger.WIFI, param = "HomeNet"))
        assertEquals(
            AutomationEventSimulator.Reason.VALUE_DIFFERS,
            AutomationEventSimulator.preview(
                wifi,
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.WIFI, "homenet"),
            ).rows.single().reason,
        )
    }

    @Test
    fun eventValueIsCleanedBeforeComparing() {
        val preview = AutomationEventSimulator.preview(
            listOf(rule()),
            AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, "  07:30  "),
        )
        assertEquals("07:30", preview.event.value)
        assertEquals(AutomationEventSimulator.Reason.MATCH, preview.rows.single().reason)
    }
}
