package com.openminis.app.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * [Doro fusion / Ultra conditional automation] Local persistence for the rule
 * list: one SharedPreferences string, no Room table, no DB version bump, no
 * migration.
 *
 * Deliberate boundaries (see the screen footer, which says the same):
 *  - this object registers nothing itself: the dynamic receiver lives in
 *    AutomationRuntime and is only registered while the master switch is ON;
 *  - no rule is executed here — saving only stores text. The runner reads the
 *    list through [load] and applies the rule's local action (log/notify);
 *  - a stored rule that no longer parses is dropped on load instead of being
 *    repaired into something the user did not write. Rules saved before the
 *    action type existed are read as [AutomationActionType.LOG].
 */
object AutomationRuleStore {
    private const val PREFS = "automation_rules_prefs"
    private const val KEY_RULES = "rules_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<AutomationRule> =
        decode(runCatching { prefs(context).getString(KEY_RULES, null) }.getOrNull())

    private fun save(context: Context, rules: List<AutomationRule>) {
        runCatching { prefs(context).edit().putString(KEY_RULES, encode(rules)).apply() }
    }

    /** Create a brand-new rule (always saved disabled). */
    fun add(
        context: Context,
        name: String,
        trigger: AutomationTrigger,
        param: String,
        actionNote: String,
        nowMs: Long = System.currentTimeMillis(),
        actionType: AutomationActionType = AutomationActionType.LOG,
    ): AutomationRulePolicy.Outcome {
        val rule = AutomationRule(
            id = UUID.randomUUID().toString(),
            name = name,
            trigger = trigger,
            param = param,
            actionNote = actionNote,
            actionType = actionType,
            enabled = false,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val outcome = AutomationRulePolicy.upsert(load(context), rule, nowMs)
        if (outcome.ok) save(context, outcome.rules)
        return outcome
    }

    /** Edit an existing rule; enabling state is preserved but re-validated. */
    fun update(
        context: Context,
        id: String,
        name: String,
        trigger: AutomationTrigger,
        param: String,
        actionNote: String,
        nowMs: Long = System.currentTimeMillis(),
        actionType: AutomationActionType = AutomationActionType.LOG,
    ): AutomationRulePolicy.Outcome {
        val current = load(context)
        val old = current.firstOrNull { it.id == id }
            ?: return AutomationRulePolicy.Outcome(current, AutomationRulePolicy.Error.NOT_FOUND)
        val candidate = old.copy(
            name = name,
            trigger = trigger,
            param = param,
            actionNote = actionNote,
            actionType = actionType,
        )
        // Edited rules go back to OFF: the user reviewed the text, not the new behaviour.
        val outcome = AutomationRulePolicy.upsert(current, candidate.copy(enabled = false), nowMs)
        if (outcome.ok) save(context, outcome.rules)
        return outcome
    }

    /** Switch one rule on/off. Turning on re-validates the stored rule. */
    fun setEnabled(
        context: Context,
        id: String,
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): AutomationRulePolicy.Outcome {
        val outcome = AutomationRulePolicy.setEnabled(load(context), id, enabled, nowMs)
        if (outcome.ok) save(context, outcome.rules)
        return outcome
    }

    fun remove(context: Context, id: String): AutomationRulePolicy.Outcome {
        val outcome = AutomationRulePolicy.remove(load(context), id)
        if (outcome.ok) save(context, outcome.rules)
        return outcome
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encode(rules: List<AutomationRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("trigger", r.trigger.wire)
                    .put("param", r.param)
                    .put("actionNote", r.actionNote)
                    .put("actionType", r.actionType.wire)
                    .put("enabled", r.enabled)
                    .put("createdAtMs", r.createdAtMs)
                    .put("updatedAtMs", r.updatedAtMs),
            )
        }
        return arr.toString()
    }

    internal fun decode(raw: String?): List<AutomationRule> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AutomationRule>(arr.length().coerceAtMost(AutomationRulePolicy.MAX_RULES))
        for (i in 0 until arr.length()) {
            if (out.size >= AutomationRulePolicy.MAX_RULES) break
            val o = arr.optJSONObject(i) ?: continue
            val trigger = AutomationTrigger.parse(o.optString("trigger", "")) ?: continue
            val rule = AutomationRule(
                id = o.optString("id", "").take(64),
                name = o.optString("name", ""),
                trigger = trigger,
                param = o.optString("param", ""),
                actionNote = o.optString("actionNote", ""),
                actionType = AutomationActionType.parse(o.optString("actionType", "")),
                enabled = o.optBoolean("enabled", false),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
            // A rule that fails validation is kept only in the OFF state, so a
            // hand-edited or older file cannot leave something enabled that the
            // page would refuse to switch on.
            val invalid = AutomationRulePolicy.validate(rule) != null
            out.add(if (invalid) rule.copy(enabled = false) else rule)
        }
        return out
    }
}
