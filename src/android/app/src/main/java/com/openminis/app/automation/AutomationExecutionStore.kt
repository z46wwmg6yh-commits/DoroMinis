package com.openminis.app.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra conditional automation] Local persistence for the
 * automation runner: master switch, daily counters/cooldowns and the run
 * history. ONE SharedPreferences file in this app's private storage — no Room
 * table, no DB version bump, no file outside the app sandbox, no network.
 *
 * Boundaries:
 *  - the master switch starts OFF and is only flipped by an explicit,
 *    confirmed tap on the settings page;
 *  - counters and history are only written when the runner actually fires a
 *    rule (or the user clears the history);
 *  - a stored value that cannot be decoded is dropped/reset instead of being
 *    repaired into something the user did not choose.
 */
object AutomationExecutionStore {

    private const val PREFS = "automation_execution_prefs"
    private const val KEY_ENABLED = "enabled_v1"
    private const val KEY_STATE = "state_v1"
    private const val KEY_LOG = "log_v1"
    private const val KEY_TIME_LAST_CHECK = "time_last_check_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ── Master switch (default OFF) ────────────────────────────────────────

    fun isRunnerEnabled(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_ENABLED, false) }.getOrDefault(false)

    fun setRunnerEnabled(context: Context, enabled: Boolean) {
        runCatching { prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply() }
    }

    // ── Daily counters / cooldowns ─────────────────────────────────────────

    fun loadState(context: Context): AutomationExecutionPolicy.State {
        val raw = runCatching { prefs(context).getString(KEY_STATE, null) }.getOrNull()
        return decodeState(raw)
    }

    fun saveState(context: Context, state: AutomationExecutionPolicy.State) {
        runCatching {
            prefs(context).edit()
                .putString(KEY_STATE, encodeState(AutomationExecutionPolicy.sanitize(state)))
                .apply()
        }
    }

    // ── Daily-time alarm bookkeeping ───────────────────────────────────────

    /** When the runner last evaluated / scheduled TIME rules (epoch ms, 0 = never). */
    fun loadTimeLastCheck(context: Context): Long =
        runCatching { prefs(context).getLong(KEY_TIME_LAST_CHECK, 0L) }.getOrDefault(0L)

    fun saveTimeLastCheck(context: Context, atMs: Long) {
        runCatching { prefs(context).edit().putLong(KEY_TIME_LAST_CHECK, atMs).apply() }
    }

    // ── Run history ────────────────────────────────────────────────────────

    fun loadLog(context: Context): List<AutomationExecutionLogPolicy.Record> {
        val raw = runCatching { prefs(context).getString(KEY_LOG, null) }.getOrNull()
        return decodeLog(raw)
    }

    /** Prepend one record (newest first, bounded) and return the new list. */
    fun prependLog(
        context: Context,
        record: AutomationExecutionLogPolicy.Record,
    ): List<AutomationExecutionLogPolicy.Record> {
        val next = AutomationExecutionLogPolicy.append(loadLog(context), record)
        runCatching { prefs(context).edit().putString(KEY_LOG, encodeLog(next)).apply() }
        return next
    }

    fun clearLog(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_LOG).apply() }
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encodeState(state: AutomationExecutionPolicy.State): String {
        val perRule = JSONObject()
        for ((k, v) in state.perRule) perRule.put(k, v)
        val last = JSONObject()
        for ((k, v) in state.lastFiredMs) last.put(k, v)
        return JSONObject()
            .put("dayKey", state.dayKey)
            .put("perRule", perRule)
            .put("total", state.total)
            .put("lastFiredMs", last)
            .toString()
    }

    internal fun decodeState(raw: String?): AutomationExecutionPolicy.State {
        if (raw.isNullOrBlank()) return AutomationExecutionPolicy.State()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return AutomationExecutionPolicy.State()
        val perRule = LinkedHashMap<String, Int>()
        val pr = o.optJSONObject("perRule")
        if (pr != null) {
            for (k in pr.keys()) {
                if (perRule.size >= AutomationRulePolicy.MAX_RULES) break
                perRule[k] = pr.optInt(k, 0)
            }
        }
        val last = LinkedHashMap<String, Long>()
        val lf = o.optJSONObject("lastFiredMs")
        if (lf != null) {
            for (k in lf.keys()) {
                if (last.size >= AutomationRulePolicy.MAX_RULES) break
                last[k] = lf.optLong(k, 0L)
            }
        }
        val decoded = AutomationExecutionPolicy.State(
            dayKey = o.optString("dayKey", ""),
            perRule = perRule,
            total = o.optInt("total", 0),
            lastFiredMs = last,
        )
        return AutomationExecutionPolicy.sanitize(decoded)
    }

    internal fun encodeLog(records: List<AutomationExecutionLogPolicy.Record>): String {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("at", r.atMs)
                    .put("ruleId", r.ruleId)
                    .put("ruleName", r.ruleName)
                    .put("trigger", r.trigger.wire)
                    .put("eventValue", r.eventValue)
                    .put("action", r.action.wire)
                    .put("note", r.note)
                    .put("outcome", r.outcome.wire),
            )
        }
        return arr.toString()
    }

    internal fun decodeLog(raw: String?): List<AutomationExecutionLogPolicy.Record> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AutomationExecutionLogPolicy.Record>(
            arr.length().coerceAtMost(AutomationExecutionLogPolicy.MAX_RECORDS),
        )
        for (i in 0 until arr.length()) {
            if (out.size >= AutomationExecutionLogPolicy.MAX_RECORDS) break
            val o = arr.optJSONObject(i) ?: continue
            val trigger = AutomationTrigger.parse(o.optString("trigger", "")) ?: continue
            val outcome = AutomationExecutionLogPolicy.Outcome.parse(o.optString("outcome", "")) ?: continue
            val record = AutomationExecutionLogPolicy.Record(
                atMs = o.optLong("at", 0L),
                ruleId = o.optString("ruleId", ""),
                ruleName = o.optString("ruleName", ""),
                trigger = trigger,
                eventValue = o.optString("eventValue", ""),
                action = AutomationActionType.parse(o.optString("action", "")),
                note = o.optString("note", ""),
                outcome = outcome,
            )
            AutomationExecutionLogPolicy.sanitize(record)?.let { out.add(it) }
        }
        return out
    }
}
