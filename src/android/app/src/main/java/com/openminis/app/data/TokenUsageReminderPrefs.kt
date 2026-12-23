package com.openminis.app.data

import android.content.Context

/**
 * [Doro fusion / token-usage reminder] Persisted threshold for the
 * per-run token-usage heads-up shown in a chat when a run has really
 * reported enough usage through the normal provider stream.
 *
 * Why tokens and not money: the price differs per model, cache hits are
 * discounted and a model group can rotate mid-run, so an estimated cost
 * would drift away from the bill. The token count the provider reported is
 * the one figure that is both available and not open to misinterpretation.
 *
 * 0 = the reminder is switched off. Default is 200_000 tokens.
 *
 * This preference only decides when a local notice is shown. It never
 * blocks, truncates or cancels a run — there is no budget enforcement here.
 */
object TokenUsageReminderPrefs {

    private const val PREFS = "token_usage_reminder_prefs"
    private const val KEY_WARN_AT = "warn_at_tokens"

    /** Default threshold: a normal long task sits around this magnitude. */
    const val DEFAULT_WARN_AT_TOKENS: Int = 200_000

    /** 0 = off. */
    const val OFF: Int = 0

    /** Upper bound accepted by [setWarnAt]; anything larger is clamped. */
    const val MAX_WARN_AT_TOKENS: Int = 10_000_000

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Stored threshold, default [DEFAULT_WARN_AT_TOKENS], never negative. */
    fun warnAt(context: Context): Int =
        prefs(context).getInt(KEY_WARN_AT, DEFAULT_WARN_AT_TOKENS)
            .coerceIn(OFF, MAX_WARN_AT_TOKENS)

    /** Persist [tokens]; negative becomes [OFF], oversized is clamped. */
    fun setWarnAt(context: Context, tokens: Int) {
        prefs(context).edit()
            .putInt(KEY_WARN_AT, tokens.coerceIn(OFF, MAX_WARN_AT_TOKENS))
            .apply()
    }

    /**
     * Parse the settings field. Blank / non-numeric / out-of-range input is
     * rejected (null) so the screen can show a localised error instead of
     * silently saving a threshold the user did not mean. 0 is valid (off).
     */
    fun parseInput(text: String): Int? {
        val raw = text.trim()
        if (raw.isEmpty() || raw.length > 9) return null
        val value = raw.toIntOrNull() ?: return null
        if (value < OFF || value > MAX_WARN_AT_TOKENS) return null
        return value
    }
}
