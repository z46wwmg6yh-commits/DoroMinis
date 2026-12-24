package com.openminis.app.automation

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion] Export / import automation rules as a plain JSON text through
 * the clipboard. Pure text conversion — no network, no sharing, no execution.
 *
 * Imported rules always start DISABLED (whatever "enabled" says in the text)
 * and still pass through the normal add/validation path, so a bad or hostile
 * snippet can only create stored notes, never a running rule.
 */
object AutomationRuleTransfer {
    const val FORMAT = "dorominis-automation-rules"
    const val VERSION = 1
    const val MAX_IMPORT = 100

    data class Draft(
        val name: String,
        val trigger: AutomationTrigger,
        val param: String,
        val actionNote: String,
        val actionType: AutomationActionType,
    )

    fun encode(rules: List<AutomationRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject()
                    .put("name", r.name)
                    .put("trigger", r.trigger.wire)
                    .put("param", r.param)
                    .put("actionNote", r.actionNote)
                    .put("actionType", r.actionType.wire)
                    .put("enabled", r.enabled),
            )
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("rules", arr)
            .toString(2)
    }

    /**
     * Parses [raw] (the JSON produced by [encode]); accepts a bare array as
     * well. Returns the valid drafts (capped at [MAX_IMPORT]) and how many
     * entries were skipped because they did not parse.
     */
    fun decode(raw: String?): Pair<List<Draft>, Int> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList<Draft>() to 0
        val arr: JSONArray = try {
            if (text.startsWith("[")) JSONArray(text)
            else JSONObject(text).optJSONArray("rules") ?: return emptyList<Draft>() to 0
        } catch (_: Exception) {
            return emptyList<Draft>() to 0
        }
        val out = ArrayList<Draft>()
        var skipped = 0
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_IMPORT) { skipped++; continue }
            val o = arr.optJSONObject(i)
            if (o == null) { skipped++; continue }
            val trigger = AutomationTrigger.parse(o.optString("trigger", ""))
            if (trigger == null) { skipped++; continue }
            val draft = Draft(
                name = o.optString("name", "").trim().take(60),
                trigger = trigger,
                param = o.optString("param", "").trim().take(120),
                actionNote = o.optString("actionNote", "").trim().take(300),
                actionType = AutomationActionType.parse(o.optString("actionType", "")),
            )
            if (draft.name.isEmpty()) { skipped++; continue }
            out.add(draft)
        }
        return out to skipped
    }
}
