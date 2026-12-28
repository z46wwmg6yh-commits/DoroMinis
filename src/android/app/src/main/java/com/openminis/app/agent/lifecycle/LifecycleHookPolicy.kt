package com.openminis.app.agent.lifecycle

/**
 * [Doro fusion / Rikka lifecycle hooks] PURE policy — no Android, no I/O, no
 * clock, so it can be exercised by plain JVM unit tests.
 *
 * The hooks feature lets the user (never the model) attach one short shell
 * command to a session lifecycle event. Everything about *when* a command may
 * run lives here so the answer is auditable in one place:
 *
 *  - the feature is OFF unless the user both enables it AND ticks the explicit
 *    authorization box after typing the command;
 *  - a blank command for an event is never fired;
 *  - editing a command revokes the previous authorization (see the prefs
 *    setter: it clears the flag), so an old "yes" can never bless new text;
 *  - the event is fired at most for the two session events below, never for
 *    chat/tool/turn events.
 */
object LifecycleHookPolicy {

    /** Sandbox script budget, mirroring the source behaviour (20 seconds). */
    const val TIMEOUT_MS: Long = 20_000L

    /** Longest command accepted by [validateCommand]. */
    const val MAX_COMMAND_LENGTH: Int = 512

    /** Stored / shown output budget so a chatty script cannot bloat the UI. */
    const val MAX_OUTPUT_CHARS: Int = 400

    enum class Event(val wire: String) {
        /** A new top-level session row was created. */
        START("start"),

        /** A session (with its child tree) was deleted. */
        END("end"),

        /** [Doro fusion] One assistant reply finished normally (per turn). */
        RESPONSE("response"),
    }

    /**
     * Immutable snapshot of the persisted settings. [authorized] is a separate
     * user act (a checkbox + save), not a side effect of [enabled].
     */
    data class Config(
        val startCommand: String = "",
        val endCommand: String = "",
        val enabled: Boolean = false,
        val authorized: Boolean = false,
        /** [Doro fusion] Per-reply hook; last so old positional callers keep working. */
        val responseCommand: String = "",
    )

    /** The command configured for [event], already validated (empty if none). */
    fun commandFor(config: Config, event: Event): String =
        validateCommand(
            when (event) {
                Event.START -> config.startCommand
                Event.END -> config.endCommand
                Event.RESPONSE -> config.responseCommand
            },
        ).orEmpty()

    /**
     * Normalise / validate a user-entered command.
     *
     * Returns the trimmed command, or null when the input must be rejected:
     * blank, longer than [MAX_COMMAND_LENGTH], or containing a newline, a
     * carriage return or a NUL — those would let one "command" silently become
     * several, which is not what the user saw in the single-line field.
     */
    fun validateCommand(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_COMMAND_LENGTH) return null
        if (trimmed.any { it == '\n' || it == '\r' || it == '\u0000' }) return null
        return trimmed
    }

    /**
     * The single gate the runtime consults before executing anything.
     * Order matters only for readability; every condition is required.
     */
    fun shouldFire(config: Config, event: Event): Boolean {
        if (!config.enabled) return false
        if (!config.authorized) return false
        return commandFor(config, event).isNotEmpty()
    }

    /**
     * Safe, bounded rendering of script output: control characters dropped and
     * the text cut to [MAX_OUTPUT_CHARS]. Nothing here decides what is secret —
     * it only keeps the screen readable; the UI shows this only after the user
     * explicitly pressed "run now".
     */
    fun redactOutput(raw: String, maxChars: Int = MAX_OUTPUT_CHARS): String {
        val clean = buildString {
            for (ch in raw) {
                when {
                    ch == '\n' || ch == '\t' -> append(ch)
                    ch.code < 0x20 || ch.code == 0x7f -> Unit
                    else -> append(ch)
                }
            }
        }.trim()
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars) + "…"
    }
}
