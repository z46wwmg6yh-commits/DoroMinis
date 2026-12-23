package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] Pure rule validation and list
 * operations. No Android, no clock, no I/O, no database, no execution: this is
 * the part that can be reasoned about and unit-tested on the JVM.
 *
 * The rules here are deliberately the same ones the settings page enforces on
 * save AND on enable — a stored rule that fails validation can never be turned
 * on, so "enabled" always means "the user saw a valid rule and switched it on".
 */
object AutomationRulePolicy {

    const val MAX_RULES = 50
    const val MAX_NAME = 40
    const val MAX_PARAM = 64
    const val MAX_ACTION_NOTE = 300

    /** Why a rule could not be saved or enabled. Mapped to strings by the UI. */
    enum class Error {
        ID_INVALID,
        NAME_BLANK,
        NAME_TOO_LONG,
        PARAM_REQUIRED,
        PARAM_UNEXPECTED,
        PARAM_TOO_LONG,
        PARAM_INVALID_TIME,
        PARAM_INVALID_BATTERY,
        PARAM_INVALID_SCREEN,
        PARAM_INVALID_PACKAGE,
        PARAM_CONTROL_CHARS,
        ACTION_TOO_LONG,
        LIMIT_REACHED,
        DUPLICATE_NAME,
        NOT_FOUND,
    }

    /** Result of a list operation: the (possibly unchanged) list plus an error. */
    data class Outcome(val rules: List<AutomationRule>, val error: Error? = null) {
        val ok: Boolean get() = error == null
    }

    private val TIME_RE = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    private val PACKAGE_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    private fun hasControl(s: String): Boolean = s.any { it.code < 0x20 || it.code == 0x7F }

    /** Trimmed, single-line form of a user string; control chars become spaces. */
    fun clean(s: String): String =
        s.map { if (it.code < 0x20 || it.code == 0x7F) ' ' else it }.joinToString("").trim()

    /** Validate one rule as it would be stored. Null = valid. */
    fun validate(rule: AutomationRule): Error? {
        if (rule.id.isBlank() || hasControl(rule.id) || rule.id.length > 64) return Error.ID_INVALID
        val name = clean(rule.name)
        if (name.isEmpty()) return Error.NAME_BLANK
        if (name.length > MAX_NAME) return Error.NAME_TOO_LONG
        if (hasControl(rule.actionNote)) return Error.PARAM_CONTROL_CHARS
        if (rule.actionNote.length > MAX_ACTION_NOTE) return Error.ACTION_TOO_LONG
        return validateParam(rule.trigger, clean(rule.param))
    }

    /** Validate the trigger parameter on its own. Null = valid. */
    fun validateParam(trigger: AutomationTrigger, rawParam: String): Error? {
        val p = clean(rawParam)
        if (!trigger.needsParam) {
            return if (p.isEmpty()) null else Error.PARAM_UNEXPECTED
        }
        if (p.isEmpty()) return Error.PARAM_REQUIRED
        if (p.length > MAX_PARAM) return Error.PARAM_TOO_LONG
        if (hasControl(p)) return Error.PARAM_CONTROL_CHARS
        return when (trigger) {
            AutomationTrigger.TIME -> if (TIME_RE.matches(p)) null else Error.PARAM_INVALID_TIME
            AutomationTrigger.BATTERY_LEVEL ->
                if (p.toIntOrNull()?.let { it in 1..100 } == true && p.all { it.isDigit() }) null
                else Error.PARAM_INVALID_BATTERY
            AutomationTrigger.SCREEN ->
                if (p.equals("on", true) || p.equals("off", true)) null else Error.PARAM_INVALID_SCREEN
            AutomationTrigger.FOREGROUND_APP ->
                if (PACKAGE_RE.matches(p)) null else Error.PARAM_INVALID_PACKAGE
            AutomationTrigger.WIFI, AutomationTrigger.NOTIFICATION -> null
            AutomationTrigger.CHARGING -> Error.PARAM_UNEXPECTED
        }
    }

    /** Canonical stored form of a rule: cleaned strings, lowercased screen param. */
    fun normalize(rule: AutomationRule): AutomationRule = rule.copy(
        name = clean(rule.name),
        param = clean(rule.param).let { if (rule.trigger == AutomationTrigger.SCREEN) it.lowercase() else it },
        actionNote = clean(rule.actionNote),
    )

    /**
     * Insert a new rule or replace the one with the same id. Refuses (and
     * returns the list unchanged) when the rule is invalid, when a DIFFERENT
     * rule already uses the same name, or when the list is at [MAX_RULES].
     */
    fun upsert(rules: List<AutomationRule>, input: AutomationRule, nowMs: Long): Outcome {
        val rule = normalize(input)
        validate(rule)?.let { return Outcome(rules, it) }
        val existingIndex = rules.indexOfFirst { it.id == rule.id }
        if (existingIndex < 0 && rules.size >= MAX_RULES) return Outcome(rules, Error.LIMIT_REACHED)
        if (rules.any { it.id != rule.id && it.name.equals(rule.name, ignoreCase = true) }) {
            return Outcome(rules, Error.DUPLICATE_NAME)
        }
        // A brand-new rule always starts disabled: enabling is a separate,
        // explicit action that re-validates.
        val fresh = if (existingIndex < 0) rule.copy(enabled = false, createdAtMs = nowMs) else rule
        val stamped = fresh.copy(updatedAtMs = nowMs)
        val next = if (existingIndex < 0) rules + stamped
        else rules.toMutableList().also { it[existingIndex] = stamped }
        return Outcome(next)
    }

    /** Turn a rule on or off. Enabling re-validates: an invalid rule stays off. */
    fun setEnabled(rules: List<AutomationRule>, id: String, enabled: Boolean, nowMs: Long): Outcome {
        val i = rules.indexOfFirst { it.id == id }
        if (i < 0) return Outcome(rules, Error.NOT_FOUND)
        val target = rules[i]
        if (enabled) validate(target)?.let { return Outcome(rules, it) }
        val next = rules.toMutableList().also { it[i] = target.copy(enabled = enabled, updatedAtMs = nowMs) }
        return Outcome(next)
    }

    /** Remove one rule by id. */
    fun remove(rules: List<AutomationRule>, id: String): Outcome {
        if (rules.none { it.id == id }) return Outcome(rules, Error.NOT_FOUND)
        return Outcome(rules.filterNot { it.id == id })
    }

    /** Enabled vs total, for the page header. */
    fun summary(rules: List<AutomationRule>): String = "${rules.count { it.enabled }} / ${rules.size}"

    /**
     * Whether a rule would be structurally eligible to fire for [trigger].
     *
     * PURE and UNUSED by any event source on purpose: this build has no
     * listener, so the only thing this answers is "is this rule well-formed
     * for this kind of event". Nothing in the app calls it during a run.
     */
    fun matchesTrigger(rule: AutomationRule, trigger: AutomationTrigger): Boolean =
        rule.enabled && rule.trigger == trigger && validate(rule) == null
}
