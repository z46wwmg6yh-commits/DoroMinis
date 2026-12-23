package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] PURE policy for an explicitly
 * SAVED simulation snapshot.
 *
 * What this is: the user presses one button on the simulation preview and the
 * already displayed verdict is frozen as a small, bounded text record so it can
 * be looked at again later. The record is a snapshot of what the preview said
 * at that moment; nothing re-evaluates it afterwards.
 *
 * What this is NOT:
 *  - NO event source and NO execution. A saved snapshot never runs the rule
 *    action note, never opens a session, never calls a tool or a model, and
 *    registers no service, alarm, receiver or listener.
 *  - NO background write. Only the settings page writes a record, and only in
 *    response to the explicit save button; nothing is saved automatically.
 *  - NO rule mutation. [AutomationRulePolicy], [AutomationRuleStore] and the
 *    stored rule list are only read here.
 *  - NO new semantics. The reasons stored are exactly the ones
 *    [AutomationEventSimulator] produced for the preview; this file never
 *    decides a match on its own.
 */
object AutomationSimHistoryPolicy {

    const val FORMAT_VERSION = 1

    /** How many snapshots are kept; the oldest are dropped on save. */
    const val MAX_RECORDS = 5

    /** Per snapshot, how many rule verdict rows are kept. */
    const val MAX_ROWS = 12

    /** Longest rule name kept in a snapshot. */
    const val MAX_NAME_CHARS = 48

    /** Longest simulated event value kept in a snapshot. */
    const val MAX_VALUE_CHARS = AutomationEventSimulator.MAX_EVENT_VALUE

    /** Timestamps above this (year 2100) are treated as nonsense and clamped. */
    const val MAX_TIMESTAMP_MS = 4102444800000L

    /** Fallback label for a rule that was saved with an empty name. */
    const val UNNAMED = "(unnamed)"

    data class Row(
        val name: String,
        val reason: AutomationEventSimulator.Reason,
    )

    /**
     * One frozen preview. [totalRules] and [matchedRules] count the whole saved
     * rule list as it was at the moment of saving, while [rows] holds at most
     * [MAX_ROWS] verdict lines — so the two numbers can be larger than
     * [rows] and the page says so.
     */
    data class Record(
        val savedAtMs: Long,
        val trigger: AutomationTrigger,
        val value: String = "",
        val totalRules: Int = 0,
        val matchedRules: Int = 0,
        val rows: List<Row> = emptyList(),
    )

    fun reasonName(reason: AutomationEventSimulator.Reason): String = reason.name

    fun reasonFromName(raw: String?): AutomationEventSimulator.Reason? =
        AutomationEventSimulator.Reason.entries.firstOrNull { it.name == raw?.trim() }

    private fun cleanName(raw: String): String {
        val collapsed = raw.trim().replace(WHITESPACE, " ")
        val shown = collapsed.ifEmpty { UNNAMED }
        return if (shown.length <= MAX_NAME_CHARS) shown else shown.take(MAX_NAME_CHARS - 1) + "…"
    }

    private fun cleanValue(raw: String): String =
        AutomationRulePolicy.clean(raw).take(MAX_VALUE_CHARS)

    private val WHITESPACE = Regex("\\s+")

    /**
     * Turn a computed [preview] into a storable record, or null when the
     * simulated event itself was malformed (there is nothing meaningful to
     * keep then). Pure: no clock, no I/O; the caller passes [savedAtMs].
     */
    fun snapshot(preview: AutomationEventSimulator.Preview, savedAtMs: Long): Record? {
        if (preview.problem != null) return null
        val rows = preview.rows.take(MAX_ROWS).map {
            Row(cleanName(it.rule.name), it.reason)
        }
        return Record(
            savedAtMs = savedAtMs.coerceIn(0L, MAX_TIMESTAMP_MS),
            trigger = preview.event.trigger,
            value = cleanValue(preview.event.value),
            totalRules = preview.rows.size.coerceAtLeast(0),
            matchedRules = preview.rows.count { it.matched }.coerceAtLeast(0),
            rows = rows,
        )
    }

    /**
     * Bounds a record read back from storage. Null when it cannot be shown at
     * all (no rows and no rules is still valid: an empty rule list). Values are
     * only clamped and re-cleaned, never invented.
     */
    fun sanitize(record: Record?): Record? {
        if (record == null) return null
        val total = record.totalRules.coerceIn(0, AutomationRulePolicy.MAX_RULES)
        val matched = record.matchedRules.coerceIn(0, total)
        val rows = record.rows
            .take(minOf(MAX_ROWS, total))
            .map { Row(cleanName(it.name), it.reason) }
        return Record(
            savedAtMs = record.savedAtMs.coerceIn(0L, MAX_TIMESTAMP_MS),
            trigger = record.trigger,
            value = cleanValue(record.value),
            totalRules = total,
            matchedRules = matched,
            rows = rows,
        )
    }

    /** Newest first, bounded to [MAX_RECORDS]; an unusable [record] is ignored. */
    fun append(existing: List<Record>, record: Record?): List<Record> {
        val safe = sanitize(record) ?: return existing.mapNotNull { sanitize(it) }.take(MAX_RECORDS)
        return (listOf(safe) + existing)
            .mapNotNull { sanitize(it) }
            .take(MAX_RECORDS)
    }
}
