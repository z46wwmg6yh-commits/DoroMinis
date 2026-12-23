package com.openminis.app.ui.chat

import com.openminis.app.data.model.LLMUsage

/**
 * [Doro fusion / token-usage reminder] Pure policy + accounting for the
 * local "you have spent about this many tokens in this run" notice.
 *
 * Ported in spirit from the rikka-ubuntu `TokenBudgetPrefs` /
 * `T-token-budget-warning` slice, retargeted onto this host's usage model:
 *
 *  - The rikka source fired mid-stream from the raw `Usage` chunk and simply
 *    added up three fields, which on this host would double-count or miss
 *    cache reads (this host merges usage field by field per attempt with
 *    `UsageChunkMerger`, and reports `inputTokens` as fresh-only). Here the
 *    figure is taken from the MERGED [LLMUsage] of each attempt, so the
 *    number in the notice is the usage the provider actually reported.
 *  - The notice is decided once per RUN, at the single run-end chokepoint
 *    (the `isStreaming` true -> false edge the context-usage hint already
 *    uses), never mid-stream: a turn that is still streaming has not
 *    finished spending, and a cancelled or failed run must not be dressed
 *    up as a successful one.
 *
 * Nothing in this file touches Android, Compose, a clock, a database or a
 * network — so [TokenUsageReminderPolicyTest] can drive it on the JVM.
 *
 * The notice is a heads-up only. It is NOT a bill, NOT a cost estimate and
 * NOT a limit: no code path here stops, truncates or blocks a run.
 */
internal object TokenUsageReminderPolicy {

    /** Mirrors the persisted default in `TokenUsageReminderPrefs`. */
    const val DEFAULT_WARN_AT_TOKENS: Int = 200_000

    /** 0 disables the reminder. */
    const val OFF: Int = 0

    /** Upper bound; mirrors `TokenUsageReminderPrefs.MAX_WARN_AT_TOKENS`. */
    const val MAX_WARN_AT_TOKENS: Int = 10_000_000

    /**
     * Real tokens for one provider response, as the host's usage model
     * defines them: fresh input + cache read + cache write + output. Matches
     * `StoredUsage.total` / the Usage page, so the notice and the Usage
     * screen cannot disagree about what a token is.
     *
     * A negative field (never produced by a parser, but this is also called
     * with hand-built usage) counts as 0 rather than reducing the sum.
     */
    fun reportedTokens(usage: LLMUsage?): Long {
        usage ?: return 0L
        val input = usage.inputTokens.toLong().coerceAtLeast(0L)
        val cacheRead = (usage.cacheReadInputTokens ?: 0).toLong().coerceAtLeast(0L)
        val cacheWrite = (usage.cacheCreationInputTokens ?: 0).toLong().coerceAtLeast(0L)
        val output = usage.outputTokens.toLong().coerceAtLeast(0L)
        return input + cacheRead + cacheWrite + output
    }

    fun normalizeThreshold(tokens: Int): Int =
        if (tokens <= OFF) OFF else minOf(tokens, MAX_WARN_AT_TOKENS)

    /** Why no notice was shown. */
    enum class Skip {
        /** Threshold is 0. */
        DISABLED,
        /** No usage was reported in this run at all. */
        NO_REPORTED_USAGE,
        /** Real usage stayed below the threshold. */
        BELOW_THRESHOLD,
        /** A notice was already shown for this run. */
        ALREADY_REMINDED,
        /** The user stopped the run. */
        CANCELLED,
        /** The run ended in an error / interruption, not a completion. */
        FAILED,
    }

    /** The notice the caller should show, with the real figures behind it. */
    data class Reminder(val runTokens: Long, val thresholdTokens: Int) {
        /** Whole thousands, the unit the notice prints. Never rounds up. */
        val runThousands: Long get() = runTokens / 1_000
        val thresholdThousands: Int get() = thresholdTokens / 1_000
    }

    data class Decision(val reminder: Reminder?, val skip: Skip?) {
        init {
            require((reminder != null) != (skip != null)) { "exactly one of reminder/skip" }
        }
    }

    /**
     * Decide whether this run earns a notice.
     *
     * [alreadyWarned] is the caller's once-per-run latch; this function never
     * mutates it — the caller flips it only after a notice was really shown,
     * so a suppressed crossing (cancelled / failed) does not burn the run.
     */
    fun decide(
        thresholdTokens: Int,
        runTokens: Long,
        alreadyWarned: Boolean,
        cancelled: Boolean,
        failed: Boolean,
    ): Decision {
        val threshold = normalizeThreshold(thresholdTokens)
        if (threshold == OFF) return Decision(null, Skip.DISABLED)
        if (cancelled) return Decision(null, Skip.CANCELLED)
        if (failed) return Decision(null, Skip.FAILED)
        if (alreadyWarned) return Decision(null, Skip.ALREADY_REMINDED)
        if (runTokens <= 0L) return Decision(null, Skip.NO_REPORTED_USAGE)
        if (runTokens < threshold.toLong()) return Decision(null, Skip.BELOW_THRESHOLD)
        return Decision(Reminder(runTokens, threshold), null)
    }
}

/**
 * Adds up what one RUN really spent, across its turns and its retries.
 *
 * The host streams a run as a sequence of attempts (one per model request:
 * every agent-loop turn plus every automatic retry / fallback). Each attempt
 * resets its merged `attemptUsage` and re-reports usage that GROWS within
 * the attempt (Anthropic sends input on `message_start` and the output count
 * later on `message_delta`). So:
 *
 *  - within an attempt the reported total is taken as a running maximum
 *    (a fresh merged value is never smaller than the previous one unless the
 *    parser legitimately restarted, and re-adding would double count);
 *  - when the next attempt starts, the finished attempt's total is settled
 *    into the run sum — a retried request really was sent and really did
 *    consume tokens, so it is not discarded.
 *
 * Any attempt that reported nothing simply leaves the sum unchanged; nothing
 * here ever estimates or invents a token count.
 */
internal class RunTokenUsageMeter {

    private var settledAttemptsTokens: Long = 0L
    private var currentAttemptTokens: Long = 0L

    val runTotal: Long get() = settledAttemptsTokens + currentAttemptTokens

    fun reset() {
        settledAttemptsTokens = 0L
        currentAttemptTokens = 0L
    }

    /** A new model request (turn / retry / fallback) is about to start. */
    fun beginAttempt() {
        if (currentAttemptTokens > 0L) {
            settledAttemptsTokens += currentAttemptTokens
            currentAttemptTokens = 0L
        }
    }

    /** The merged usage of the attempt in flight, as reported so far. */
    fun observeAttemptUsage(usage: LLMUsage?) {
        val total = TokenUsageReminderPolicy.reportedTokens(usage)
        if (total > currentAttemptTokens) currentAttemptTokens = total
    }
}

/**
 * Stateful gate the ViewModel drives: one instance per chat ViewModel,
 * reset at the start of every run.
 *
 * [thresholdTokens] is snapshotted by [beginRun] so changing the setting
 * mid-run cannot retroactively change what an in-flight run is compared
 * against.
 */
internal class TokenUsageReminderGate(
    private val meter: RunTokenUsageMeter = RunTokenUsageMeter(),
) {
    var thresholdTokens: Int = TokenUsageReminderPolicy.DEFAULT_WARN_AT_TOKENS
        private set

    var warnedThisRun: Boolean = false
        private set

    val runTokens: Long get() = meter.runTotal

    /** Start of a run. Resets the tally and the once-per-run latch. */
    fun beginRun(thresholdTokens: Int) {
        this.thresholdTokens = TokenUsageReminderPolicy.normalizeThreshold(thresholdTokens)
        meter.reset()
        warnedThisRun = false
    }

    fun beginAttempt() = meter.beginAttempt()

    fun observeAttemptUsage(usage: LLMUsage?) = meter.observeAttemptUsage(usage)

    /**
     * Run ended. Returns the notice to show, or null when the run earns
     * none. The latch is set only when a notice is returned, so a caller
     * that decides not to render (e.g. a headless helper VM) does not lose
     * the reminder for a real user run.
     */
    fun endRun(cancelled: Boolean, failed: Boolean): TokenUsageReminderPolicy.Reminder? {
        val decision = TokenUsageReminderPolicy.decide(
            thresholdTokens = thresholdTokens,
            runTokens = meter.runTotal,
            alreadyWarned = warnedThisRun,
            cancelled = cancelled,
            failed = failed,
        )
        val reminder = decision.reminder ?: return null
        warnedThisRun = true
        return reminder
    }

    /** Drop the in-flight tally without deciding anything (cancel path). */
    fun discardRun() {
        meter.reset()
        warnedThisRun = false
    }
}
