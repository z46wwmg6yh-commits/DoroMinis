package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] LOCAL event SIMULATION preview.
 *
 * What this is: the user types one hypothetical event (a trigger kind plus a
 * value) and this object answers, purely in memory, which saved rules WOULD
 * match it and why the others would not. It is a reasoning aid for the saved
 * rule list, nothing more.
 *
 * What this is NOT:
 *  - NO event source. Nothing here observes Wi-Fi, charging, battery, screen,
 *    foreground apps or notifications, and no Android API is touched.
 *  - NO execution. A match never runs the rule action note, never opens a
 *    session, never calls a tool or a model.
 *  - NO persistence. The simulated event is not written anywhere; the saved
 *    rule list is only READ through [AutomationRulePolicy].
 *  - NO threshold inference. A battery value matches only the rule storing
 *    the same number; this preview does not invent "crossed below" semantics
 *    that the stored rule model never declared.
 *
 * All value checks reuse [AutomationRulePolicy.validateParam] so a simulated
 * value obeys exactly the same syntax the edit form enforces.
 */
object AutomationEventSimulator {

    /** Max characters accepted for a simulated event value. */
    const val MAX_EVENT_VALUE = 64

    /** Why one saved rule does or does not match the simulated event. */
    enum class Reason {
        /** Trigger kind and value both match, rule is on and valid. */
        MATCH,
        /** The rule watches a different trigger kind. */
        TRIGGER_DIFFERS,
        /** Same trigger kind but the stored value does not fit the event. */
        VALUE_DIFFERS,
        /** The rule is switched off. */
        RULE_DISABLED,
        /** The stored rule no longer passes validation. */
        RULE_INVALID,
    }

    /** One hypothetical event. [value] is empty for triggers that need none. */
    data class SimulatedEvent(
        val trigger: AutomationTrigger,
        val value: String = "",
    )

    /** Verdict for one saved rule. */
    data class Row(
        val rule: AutomationRule,
        val reason: Reason,
    ) {
        val matched: Boolean get() = reason == Reason.MATCH
    }

    /**
     * Result of a preview. [problem] is non-null when the simulated event
     * itself is malformed; [rows] is then empty because comparing a malformed
     * event would only produce noise.
     */
    data class Preview(
        val event: SimulatedEvent,
        val rows: List<Row>,
        val problem: AutomationRulePolicy.Error? = null,
    ) {
        val matched: List<AutomationRule> get() = rows.filter { it.matched }.map { it.rule }
    }

    /** Validate the simulated event value on its own. Null = usable. */
    fun validateEvent(event: SimulatedEvent): AutomationRulePolicy.Error? {
        val v = AutomationRulePolicy.clean(event.value)
        if (v.length > MAX_EVENT_VALUE) return AutomationRulePolicy.Error.PARAM_TOO_LONG
        return AutomationRulePolicy.validateParam(event.trigger, v)
    }

    /**
     * Whether [eventValue] satisfies the trigger parameter [ruleParam] of a
     * rule whose trigger already equals the event trigger. Both strings are
     * expected to be cleaned. Called only for a rule that is enabled and
     * valid.
     */
    fun matchesValue(trigger: AutomationTrigger, ruleParam: String, eventValue: String): Boolean {
        val rule = AutomationRulePolicy.clean(ruleParam)
        val value = AutomationRulePolicy.clean(eventValue)
        return when (trigger) {
            // Both sides carry no value; the syntax check already refused a
            // non-empty value for this trigger, so emptiness is the whole test.
            AutomationTrigger.CHARGING -> rule.isEmpty() && value.isEmpty()
            // Exact clock match in canonical stored form.
            AutomationTrigger.TIME -> rule == value
            // Wi-Fi SSIDs are case-sensitive, so this is an exact comparison.
            AutomationTrigger.WIFI -> rule == value
            // Exact integer equality: no threshold or crossing is inferred.
            AutomationTrigger.BATTERY_LEVEL ->
                rule.toIntOrNull() != null && rule.toIntOrNull() == value.toIntOrNull()
            // Stored param is normalised to lower case by the edit form.
            AutomationTrigger.SCREEN -> rule.equals(value, ignoreCase = true)
            // Package names: exact match of the simulated foreground package.
            AutomationTrigger.FOREGROUND_APP -> rule == value
            // Stored param may be a package name OR a keyword, so the
            // simulated notification text matches when it contains it.
            AutomationTrigger.NOTIFICATION ->
                rule.isNotEmpty() && value.contains(rule, ignoreCase = true)
        }
    }

    /** Verdict for one rule against an already-validated event. Pure. */
    fun verdict(rule: AutomationRule, event: SimulatedEvent): Reason {
        if (AutomationRulePolicy.validate(rule) != null) return Reason.RULE_INVALID
        if (!rule.enabled) return Reason.RULE_DISABLED
        if (rule.trigger != event.trigger) return Reason.TRIGGER_DIFFERS
        return if (matchesValue(event.trigger, rule.param, event.value)) Reason.MATCH
        else Reason.VALUE_DIFFERS
    }

    /**
     * Compare the saved [rules] against one simulated [event]. Pure: no I/O,
     * no clock, no side effects; the returned rows keep the input order.
     */
    fun preview(rules: List<AutomationRule>, event: SimulatedEvent): Preview {
        val cleaned = event.copy(value = AutomationRulePolicy.clean(event.value))
        val problem = validateEvent(cleaned)
        if (problem != null) return Preview(cleaned, emptyList(), problem)
        return Preview(cleaned, rules.map { Row(it, verdict(it, cleaned)) }, null)
    }
}
