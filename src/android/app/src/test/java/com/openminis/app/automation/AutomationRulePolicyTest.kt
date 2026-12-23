package com.openminis.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra conditional automation] Pure JVM tests — DECLARED ONLY,
 * not run this round. They pin the validation boundary: a stored rule can
 * never be enabled unless the user-facing validation passes.
 */
class AutomationRulePolicyTest {

    private fun rule(
        name: String = "Wake",
        trigger: AutomationTrigger = AutomationTrigger.TIME,
        param: String = "07:30",
        enabled: Boolean = false,
        id: String = "r1",
    ) = AutomationRule(id = id, name = name, trigger = trigger, param = param, enabled = enabled)

    @Test
    fun validTimeRulePasses() {
        assertNull(AutomationRulePolicy.validate(rule()))
    }

    @Test
    fun timeParamMustBe24Hour() {
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_TIME, AutomationRulePolicy.validate(rule(param = "24:00")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_TIME, AutomationRulePolicy.validate(rule(param = "7:30")))
        assertNull(AutomationRulePolicy.validate(rule(param = "23:59")))
    }

    @Test
    fun batteryParamIsOneToHundred() {
        val t = AutomationTrigger.BATTERY_LEVEL
        assertNull(AutomationRulePolicy.validate(rule(trigger = t, param = "80")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_BATTERY, AutomationRulePolicy.validate(rule(trigger = t, param = "0")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_BATTERY, AutomationRulePolicy.validate(rule(trigger = t, param = "101")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_BATTERY, AutomationRulePolicy.validate(rule(trigger = t, param = "8 0")))
    }

    @Test
    fun chargingTakesNoParamAndRejectsOne() {
        assertNull(AutomationRulePolicy.validate(rule(trigger = AutomationTrigger.CHARGING, param = "")))
        assertEquals(
            AutomationRulePolicy.Error.PARAM_UNEXPECTED,
            AutomationRulePolicy.validate(rule(trigger = AutomationTrigger.CHARGING, param = "x")),
        )
    }

    @Test
    fun screenParamIsOnOrOffOnly() {
        val t = AutomationTrigger.SCREEN
        assertNull(AutomationRulePolicy.validate(rule(trigger = t, param = "ON")))
        assertNull(AutomationRulePolicy.validate(rule(trigger = t, param = "off")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_SCREEN, AutomationRulePolicy.validate(rule(trigger = t, param = "yes")))
    }

    @Test
    fun appParamLooksLikeAPackage() {
        val t = AutomationTrigger.FOREGROUND_APP
        assertNull(AutomationRulePolicy.validate(rule(trigger = t, param = "com.example.app")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_PACKAGE, AutomationRulePolicy.validate(rule(trigger = t, param = "not a package")))
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_PACKAGE, AutomationRulePolicy.validate(rule(trigger = t, param = "singleword")))
    }

    @Test
    fun newRulesAreAlwaysSavedOff() {
        val out = AutomationRulePolicy.upsert(emptyList(), rule(enabled = true), nowMs = 1_000L)
        assertTrue(out.ok)
        assertEquals(1, out.rules.size)
        assertFalse(out.rules[0].enabled)
        assertEquals(1_000L, out.rules[0].createdAtMs)
    }

    @Test
    fun enablingRevalidatesTheStoredRule() {
        val bad = listOf(rule(param = "99:99", id = "bad"))
        val out = AutomationRulePolicy.setEnabled(bad, "bad", true, nowMs = 5L)
        assertEquals(AutomationRulePolicy.Error.PARAM_INVALID_TIME, out.error)
        assertFalse(out.rules[0].enabled)
    }

    @Test
    fun enablingAValidRuleWorks() {
        val out = AutomationRulePolicy.setEnabled(listOf(rule(id = "a")), "a", true, nowMs = 7L)
        assertTrue(out.ok)
        assertTrue(out.rules[0].enabled)
        assertEquals(7L, out.rules[0].updatedAtMs)
    }

    @Test
    fun duplicateNamesAreRefusedAcrossDifferentIds() {
        val existing = listOf(rule(name = "Wake", id = "a"))
        val out = AutomationRulePolicy.upsert(existing, rule(name = "wake", id = "b"), nowMs = 1L)
        assertEquals(AutomationRulePolicy.Error.DUPLICATE_NAME, out.error)
        assertEquals(1, out.rules.size)
    }

    @Test
    fun ruleCountIsCapped() {
        val many = (0 until AutomationRulePolicy.MAX_RULES).map { rule(name = "r$it", id = "id$it") }
        val out = AutomationRulePolicy.upsert(many, rule(name = "extra", id = "new"), nowMs = 1L)
        assertEquals(AutomationRulePolicy.Error.LIMIT_REACHED, out.error)
    }

    @Test
    fun removeUnknownRuleReportsNotFound() {
        assertEquals(AutomationRulePolicy.Error.NOT_FOUND, AutomationRulePolicy.remove(emptyList(), "nope").error)
    }

    @Test
    fun matchesTriggerRequiresEnabledAndValid() {
        val off = listOf(rule(id = "a", enabled = false))
        assertFalse(AutomationRulePolicy.matchesTrigger(off[0], AutomationTrigger.TIME))
        val on = AutomationRulePolicy.setEnabled(off, "a", true, nowMs = 1L).rules[0]
        assertTrue(AutomationRulePolicy.matchesTrigger(on, AutomationTrigger.TIME))
        assertFalse(AutomationRulePolicy.matchesTrigger(on, AutomationTrigger.WIFI))
        assertNotNull(AutomationRulePolicy.summary(listOf(on)))
    }
}
