package com.openminis.app.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra conditional automation] Local persistence for the
 * explicitly saved simulation snapshots: ONE SharedPreferences string in this
 * app's private storage. No Room table, no DB version bump, no file outside
 * the app sandbox, no network.
 *
 * Boundaries:
 *  - written ONLY by [save], which the settings page calls from its explicit
 *    "save this result" button — nothing is saved on a timer or in the
 *    background;
 *  - the stored text is a frozen summary (event kind, simulated value, counts,
 *    bounded rule names + verdict names) and is never re-evaluated;
 *  - a record that cannot be decoded is dropped on load instead of being
 *    repaired into something the user did not save.
 */
object AutomationSimHistoryStore {

    private const val PREFS = "automation_sim_history_prefs"
    private const val KEY_RECORDS = "records_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Never throws: a missing or corrupt value yields an empty list. */
    fun load(context: Context): List<AutomationSimHistoryPolicy.Record> =
        decode(runCatching { prefs(context).getString(KEY_RECORDS, null) }.getOrNull())

    /** Append one snapshot (newest first, bounded) and persist; returns the new list. */
    fun save(
        context: Context,
        record: AutomationSimHistoryPolicy.Record,
    ): List<AutomationSimHistoryPolicy.Record> {
        val next = AutomationSimHistoryPolicy.append(load(context), record)
        runCatching { prefs(context).edit().putString(KEY_RECORDS, encode(next)).apply() }
        return next
    }

    fun clear(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_RECORDS).apply() }
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encode(records: List<AutomationSimHistoryPolicy.Record>): String {
        val arr = JSONArray()
        for (r in records) {
            val rows = JSONArray()
            for (row in r.rows) {
                rows.put(
                    JSONObject()
                        .put("name", row.name)
                        .put("reason", AutomationSimHistoryPolicy.reasonName(row.reason)),
                )
            }
            arr.put(
                JSONObject()
                    .put("at", r.savedAtMs)
                    .put("trigger", r.trigger.wire)
                    .put("value", r.value)
                    .put("total", r.totalRules)
                    .put("matched", r.matchedRules)
                    .put("rows", rows),
            )
        }
        return JSONObject()
            .put("v", AutomationSimHistoryPolicy.FORMAT_VERSION)
            .put("records", arr)
            .toString()
    }

    internal fun decode(raw: String?): List<AutomationSimHistoryPolicy.Record> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (root.optInt("v", 0) != AutomationSimHistoryPolicy.FORMAT_VERSION) return emptyList()
        val arr = root.optJSONArray("records") ?: return emptyList()
        val out = ArrayList<AutomationSimHistoryPolicy.Record>(
            arr.length().coerceAtMost(AutomationSimHistoryPolicy.MAX_RECORDS),
        )
        for (i in 0 until arr.length()) {
            if (out.size >= AutomationSimHistoryPolicy.MAX_RECORDS) break
            val o = arr.optJSONObject(i) ?: continue
            val trigger = AutomationTrigger.parse(o.optString("trigger", "")) ?: continue
            val rowsJson = o.optJSONArray("rows")
            val rows = ArrayList<AutomationSimHistoryPolicy.Row>()
            if (rowsJson != null) {
                for (j in 0 until rowsJson.length()) {
                    if (rows.size >= AutomationSimHistoryPolicy.MAX_ROWS) break
                    val ro = rowsJson.optJSONObject(j) ?: continue
                    val reason = AutomationSimHistoryPolicy.reasonFromName(ro.optString("reason", ""))
                        ?: continue
                    rows.add(
                        AutomationSimHistoryPolicy.Row(
                            name = ro.optString("name", ""),
                            reason = reason,
                        ),
                    )
                }
            }
            val record = AutomationSimHistoryPolicy.Record(
                savedAtMs = o.optLong("at", 0L),
                trigger = trigger,
                value = o.optString("value", ""),
                totalRules = o.optInt("total", -1),
                matchedRules = o.optInt("matched", -1),
                rows = rows,
            )
            val safe = AutomationSimHistoryPolicy.sanitize(record) ?: continue
            out.add(safe)
        }
        return out
    }
}
