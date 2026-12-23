package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] PURE policy for the local run
 * history of the automation runner.
 *
 * One record = one rule that actually fired: when, which rule, the event
 * value, the action kind, a bounded copy of the rule's note (what was logged
 * or shown in the notification) and the outcome. Newest first, at most
 * [MAX_RECORDS]. Local text only — never uploaded, never re-run.
 *
 * Nothing here executes anything; the runtime writes records and this file
 * only shapes, bounds and validates them.
 */
object AutomationExecutionLogPolicy {

    const val FORMAT_VERSION = 1

    /** How many run records are kept; the oldest are dropped. */
    const val MAX_RECORDS = 20

    const val MAX_NAME_CHARS = 40
    const val MAX_VALUE_CHARS = AutomationEventSimulator.MAX_EVENT_VALUE
    const val MAX_NOTE_CHARS = 120

    /** Timestamps above this (year 2100) are treated as nonsense. */
    const val MAX_TIMESTAMP_MS = 4102444800000L

    /** What happened when the action tried to run. */
    enum class Outcome(val wire: String) {
        /** LOG action: the record was written. */
        LOGGED("logged"),
        /** NOTIFY action: a local notification was posted. */
        NOTIFIED("notified"),
        /** NOTIFY action: notifications are not allowed/available, nothing posted. */
        NOTIFY_UNAVAILABLE("notify_unavailable"),
        /** The action threw; nothing else was attempted. */
        ERROR("error");

        companion object {
            fun parse(raw: String?): Outcome? =
                entries.firstOrNull { it.wire == raw?.trim()?.lowercase() }
        }
    }

    data class Record(
        val atMs: Long,
        val ruleId: String,
        val ruleName: String,
        val trigger: AutomationTrigger,
        val eventValue: String,
        val action: AutomationActionType,
        val note: String,
        val outcome: Outcome,
    )

    /** Single-line, control-free, bounded copy of an arbitrary string. */
    fun clip(raw: String, max: Int): String {
        val cleaned = AutomationRulePolicy.clean(raw)
        return if (cleaned.length <= max) cleaned else cleaned.take((max - 1).coerceAtLeast(0)) + "…"
    }

    /** Build the record for one fired rule. Always returns a bounded record. */
    fun record(
        rule: AutomationRule,
        eventValue: String,
        outcome: Outcome,
        atMs: Long,
    ): Record = Record(
        atMs = atMs.coerceIn(0L, MAX_TIMESTAMP_MS),
        ruleId = rule.id.take(64),
        ruleName = clip(rule.name, MAX_NAME_CHARS).ifEmpty { UNNAMED },
        trigger = rule.trigger,
        eventValue = clip(eventValue, MAX_VALUE_CHARS),
        action = rule.actionType,
        note = clip(rule.actionNote, MAX_NOTE_CHARS),
        outcome = outcome,
    )

    const val UNNAMED = "(unnamed)"

    /** Newest first, bounded to [MAX_RECORDS]. */
    fun append(existing: List<Record>, record: Record): List<Record> =
        (listOf(record) + existing).take(MAX_RECORDS)

    /** Re-bound a decoded record; returns null when it is too broken to keep. */
    fun sanitize(record: Record): Record? {
        if (record.ruleId.isBlank() || record.ruleId.length > 64) return null
        if (record.atMs !in 1..MAX_TIMESTAMP_MS) return null
        return record.copy(
            ruleName = clip(record.ruleName, MAX_NAME_CHARS).ifEmpty { UNNAMED },
            eventValue = clip(record.eventValue, MAX_VALUE_CHARS),
            note = clip(record.note, MAX_NOTE_CHARS),
        )
    }
}
