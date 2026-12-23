package com.openminis.app.agent.lifecycle

/**
 * [Doro fusion / Rikka lifecycle hooks] PURE policy for the read-only list of
 * EXPLICIT manual hook runs.
 *
 * What this is: a bounded, timestamped line per "run the start command once
 * now" tap, so the user can see what happened the last few times they pressed
 * it. The stored line is only the status head — the exit code and duration, or
 * the generic not-run reason — never the script output body and never the
 * command text.
 *
 * What this is NOT:
 *  - NO new trigger. Nothing here fires a hook, schedules one, observes a chat
 *    turn or a response, or adds an event to [LifecycleHookPolicy.Event]; the
 *    two session events stay the only ones.
 *  - NO capture of automatic runs. [LifecycleHooks.fire] is untouched and its
 *    automatic fires still store nothing.
 *  - NO execution and NO permission change: this file only formats and bounds
 *    text the caller already obtained.
 */
object LifecycleRunHistoryPolicy {

    const val FORMAT_VERSION = 1

    /** How many manual-run lines are kept; the oldest are dropped on save. */
    const val MAX_RECORDS = 10

    /** Longest stored status line. */
    const val MAX_OUTCOME_CHARS = 80

    /** Timestamps above this (year 2100) are treated as nonsense and clamped. */
    const val MAX_TIMESTAMP_MS = 4102444800000L

    data class Run(
        val eventWire: String,
        val atMs: Long,
        val outcome: String = "",
    )

    /** Only the two existing lifecycle events are ever recorded. */
    fun validEvent(wire: String?): Boolean {
        val w = wire?.trim() ?: return false
        return LifecycleHookPolicy.Event.entries.any { it.wire == w }
    }

    /**
     * Status head of a run result: the FIRST line only (the "[exit code] in
     * [ms]" line [LifecycleHooks.runNow] emits, or a generic not-run reason),
     * control characters dropped and bounded. The output body below the first
     * newline is deliberately discarded, so it can never end up on disk.
     */
    fun outcomeSummary(raw: String?, maxChars: Int = MAX_OUTCOME_CHARS): String {
        val firstLine = raw.orEmpty().lineSequence().firstOrNull()?.trim().orEmpty()
        return LifecycleHookPolicy.redactOutput(firstLine, maxChars)
    }

    /** Build a record for one explicit manual run. */
    fun record(
        event: LifecycleHookPolicy.Event,
        atMs: Long,
        rawOutcome: String?,
    ): Run = Run(
        eventWire = event.wire,
        atMs = atMs.coerceIn(0L, MAX_TIMESTAMP_MS),
        outcome = outcomeSummary(rawOutcome),
    )

    /** Bounds a stored record; null when its event is not one of the two. */
    fun sanitize(run: Run?): Run? {
        if (run == null || !validEvent(run.eventWire)) return null
        return Run(
            eventWire = run.eventWire.trim(),
            atMs = run.atMs.coerceIn(0L, MAX_TIMESTAMP_MS),
            outcome = outcomeSummary(run.outcome),
        )
    }

    /** Newest first, bounded to [MAX_RECORDS]; an unusable [run] is ignored. */
    fun append(existing: List<Run>, run: Run?): List<Run> {
        val safe = sanitize(run) ?: return existing.mapNotNull { sanitize(it) }.take(MAX_RECORDS)
        return (listOf(safe) + existing)
            .mapNotNull { sanitize(it) }
            .take(MAX_RECORDS)
    }
}
