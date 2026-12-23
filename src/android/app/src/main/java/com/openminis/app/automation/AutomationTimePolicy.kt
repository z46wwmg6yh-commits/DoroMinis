package com.openminis.app.automation

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * [Doro fusion / automation runner v2] PURE time-trigger arithmetic.
 *
 * Daily `HH:MM` rules are the one trigger that needs no new system stream:
 * the runner schedules an AlarmManager alarm for the next occurrence and, when
 * the alarm fires (possibly a little late — Android inexact alarms and Doze
 * can delay it), asks this object which saved `HH:MM` rules became due since
 * the previous check. No Android types, no clock: the caller passes `nowMs`.
 */
object AutomationTimePolicy {

    private val TIME_RE = Regex("^([01][0-9]|2[0-3]):([0-5][0-9])$")

    /** Minutes since local midnight for a valid `HH:MM`, else null. */
    fun parseMinutes(hhmm: String): Int? {
        val m = TIME_RE.matchEntire(hhmm.trim()) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    /** Local wall-clock time on the day of [nowMs] at [minutes], zero seconds. */
    private fun onDay(nowMs: Long, minutes: Int, dayOffset: Int, tz: TimeZone): Long {
        val c = Calendar.getInstance(tz, Locale.US)
        c.timeInMillis = nowMs
        c.set(Calendar.HOUR_OF_DAY, minutes / 60)
        c.set(Calendar.MINUTE, minutes % 60)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (dayOffset != 0) c.add(Calendar.DAY_OF_YEAR, dayOffset)
        return c.timeInMillis
    }

    /** The first occurrence of [hhmm] strictly after [nowMs], or null if invalid. */
    fun nextOccurrence(nowMs: Long, hhmm: String, tz: TimeZone = TimeZone.getDefault()): Long? {
        val minutes = parseMinutes(hhmm) ?: return null
        val today = onDay(nowMs, minutes, 0, tz)
        return if (today > nowMs) today else onDay(nowMs, minutes, 1, tz)
    }

    /** The most recent occurrence of [hhmm] at or before [nowMs], or null if invalid. */
    fun latestOccurrence(nowMs: Long, hhmm: String, tz: TimeZone = TimeZone.getDefault()): Long? {
        val minutes = parseMinutes(hhmm) ?: return null
        val today = onDay(nowMs, minutes, 0, tz)
        return if (today <= nowMs) today else onDay(nowMs, minutes, -1, tz)
    }

    /**
     * Earliest next occurrence across enabled, valid TIME rules — the moment
     * the runner should schedule its next alarm for. Null when there is none.
     */
    fun nextAlarm(
        rules: List<AutomationRule>,
        nowMs: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): Long? = rules.asSequence()
        .filter { it.enabled && it.trigger == AutomationTrigger.TIME }
        .filter { AutomationRulePolicy.validate(it) == null }
        .mapNotNull { nextOccurrence(nowMs, it.param, tz) }
        .minOrNull()

    /**
     * Distinct `HH:MM` values whose most recent occurrence lies in
     * `(lastCheckMs, nowMs]` — i.e. rules that are due now even when the
     * alarm arrived late. A non-positive [lastCheckMs] (never scheduled yet)
     * yields nothing rather than replaying older occurrences.
     */
    fun dueParams(
        rules: List<AutomationRule>,
        lastCheckMs: Long,
        nowMs: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): List<String> {
        if (lastCheckMs <= 0L || lastCheckMs >= nowMs) return emptyList()
        val out = LinkedHashSet<String>()
        for (r in rules) {
            if (!r.enabled || r.trigger != AutomationTrigger.TIME) continue
            if (AutomationRulePolicy.validate(r) != null) continue
            val occ = latestOccurrence(nowMs, r.param, tz) ?: continue
            if (occ > lastCheckMs) out.add(r.param)
        }
        return out.toList()
    }
}
