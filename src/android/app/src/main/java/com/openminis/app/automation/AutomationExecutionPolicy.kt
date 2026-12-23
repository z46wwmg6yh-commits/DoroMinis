package com.openminis.app.automation

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / Ultra conditional automation] PURE policy for the local
 * automation runner.
 *
 * Given one event that a live event source already produced, this decides
 * which enabled, valid rules may fire right now and which ones are held back
 * by the per-rule cooldown or the daily caps. No Android, no clock, no I/O:
 * the caller passes `nowMs` and persists the returned [State].
 *
 * Only [LIVE_TRIGGERS] can fire in this build — the dynamic-receiver
 * broadcasts (charging / battery / screen), daily TIME rules driven by the
 * runner's single AlarmManager alarm, and the optional accessibility /
 * notification-listener hooks (foreground app / notification). A rule for any
 * other trigger (currently only WIFI) stays a saved note and is never run.
 */
object AutomationExecutionPolicy {

    /**
     * Trigger kinds with a real event source in this build: the three
     * in-process system broadcasts, the daily TIME rule (one AlarmManager
     * alarm, AutomationTimeScheduler), and the two hooks into the app's
     * OPTIONAL accessibility / notification-listener services
     * (FOREGROUND_APP / NOTIFICATION — they only fire while the user has that
     * service enabled). WIFI is the only saved-but-not-watched trigger left.
     */
    val LIVE_TRIGGERS: Set<AutomationTrigger> = setOf(
        AutomationTrigger.TIME,
        AutomationTrigger.CHARGING,
        AutomationTrigger.BATTERY_LEVEL,
        AutomationTrigger.SCREEN,
        AutomationTrigger.FOREGROUND_APP,
        AutomationTrigger.NOTIFICATION,
    )

    /** Minimum gap between two fires of the same rule. */
    const val COOLDOWN_MS = 60_000L

    /** Maximum fires of one rule per local calendar day. */
    const val MAX_PER_RULE_PER_DAY = 20

    /** Maximum fires across all rules per local calendar day. */
    const val MAX_TOTAL_PER_DAY = 100

    /** Timestamps above this (year 2100) are nonsense and are clamped/dropped. */
    const val MAX_TIMESTAMP_MS = 4102444800000L

    private val DAY_KEY_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /** Why a matched rule was held back for this event. */
    enum class SkipReason { COOLDOWN, RULE_DAILY_LIMIT, TOTAL_DAILY_LIMIT }

    /**
     * Counters for one local calendar day plus the last fire time per rule.
     * [lastFiredMs] is kept across day rollover so a 23:59 fire still holds
     * the 60 second cooldown at 00:00.
     */
    data class State(
        val dayKey: String = "",
        val perRule: Map<String, Int> = emptyMap(),
        val total: Int = 0,
        val lastFiredMs: Map<String, Long> = emptyMap(),
    ) {
        /** Reset the daily counters when the day changed; keep last fire times. */
        fun forDay(key: String): State =
            if (key == dayKey) this else State(dayKey = key, lastFiredMs = lastFiredMs)
    }

    data class Skipped(val rule: AutomationRule, val reason: SkipReason)

    /** Rules to fire now (saved order), rules held back, and the next state. */
    data class Plan(
        val fire: List<AutomationRule>,
        val skipped: List<Skipped>,
        val state: State,
    )

    /** Local calendar day key used for the daily caps. */
    fun dayKey(nowMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

    /**
     * Plan one event. Pure. [event] must be an event the caller really
     * observed; it is validated with the same syntax the settings page uses.
     */
    fun plan(
        rules: List<AutomationRule>,
        event: AutomationEventSimulator.SimulatedEvent,
        state: State,
        nowMs: Long,
        dayKey: String = dayKey(nowMs),
    ): Plan {
        val base = state.forDay(dayKey)
        if (event.trigger !in LIVE_TRIGGERS) return Plan(emptyList(), emptyList(), base)
        val preview = AutomationEventSimulator.preview(rules, event)
        if (preview.problem != null) return Plan(emptyList(), emptyList(), base)

        // Drop fire times that are stale (past the cooldown) or in the future
        // (clock moved backwards), so the map stays small and cannot block.
        var lastFired = base.lastFiredMs.filterValues { t ->
            t in 1..MAX_TIMESTAMP_MS && nowMs >= t && nowMs - t < COOLDOWN_MS
        }
        var counts = base.perRule
        var total = base.total.coerceIn(0, MAX_TOTAL_PER_DAY)
        val fire = ArrayList<AutomationRule>()
        val skipped = ArrayList<Skipped>()

        for (row in preview.rows) {
            if (!row.matched) continue
            val rule = row.rule
            val last = lastFired[rule.id]
            if (last != null && nowMs - last < COOLDOWN_MS) {
                skipped.add(Skipped(rule, SkipReason.COOLDOWN))
                continue
            }
            if (total >= MAX_TOTAL_PER_DAY) {
                skipped.add(Skipped(rule, SkipReason.TOTAL_DAILY_LIMIT))
                continue
            }
            val used = counts[rule.id] ?: 0
            if (used >= MAX_PER_RULE_PER_DAY) {
                skipped.add(Skipped(rule, SkipReason.RULE_DAILY_LIMIT))
                continue
            }
            // A rule with an empty id would collapse counters across rules;
            // validation already refuses that, so this is only a guard.
            if (rule.id.isBlank()) continue
            fire.add(rule)
            counts = counts + (rule.id to (used + 1))
            total += 1
            lastFired = lastFired + (rule.id to nowMs)
        }
        return Plan(fire, skipped, State(dayKey, counts, total, lastFired))
    }

    /** Clamp a decoded state into valid ranges; never throws. Pure. */
    fun sanitize(state: State): State = State(
        dayKey = if (DAY_KEY_RE.matches(state.dayKey)) state.dayKey else "",
        perRule = state.perRule.entries
            .filter { it.key.isNotBlank() && it.key.length <= 64 }
            .associate { it.key to it.value.coerceIn(0, MAX_PER_RULE_PER_DAY) }
            .let { m -> if (m.size <= AutomationRulePolicy.MAX_RULES) m else m.entries.take(AutomationRulePolicy.MAX_RULES).associate { it.key to it.value } },
        total = state.total.coerceIn(0, MAX_TOTAL_PER_DAY),
        lastFiredMs = state.lastFiredMs.entries
            .filter { it.key.isNotBlank() && it.key.length <= 64 && it.value in 1..MAX_TIMESTAMP_MS }
            .associate { it.key to it.value }
            .let { m -> if (m.size <= AutomationRulePolicy.MAX_RULES) m else m.entries.take(AutomationRulePolicy.MAX_RULES).associate { it.key to it.value } },
    )
}
