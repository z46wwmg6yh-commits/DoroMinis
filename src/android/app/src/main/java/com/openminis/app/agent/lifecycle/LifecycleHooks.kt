package com.openminis.app.agent.lifecycle

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * [Doro fusion / Rikka lifecycle hooks] Persistence + the only execution
 * entry point for the START/END session hooks.
 *
 * Boundaries (deliberate, all enforced here):
 *  - Default OFF, and a command never runs unless [isAuthorized] is true —
 *    which the settings screen only sets when the user ticks the explicit
 *    authorization box and presses save.
 *  - Editing a command clears the authorization flag (see [setCommands]), so a
 *    permission given for one string can never silently apply to another.
 *  - Only two trigger points call [fire]: a new top-level session
 *    (ChatRepository.createSession) and a session delete
 *    (SessionDeleter.deleteTree). Helper/child sessions never trigger.
 *  - Each run is a single sandbox shell script bounded by
 *    [LifecycleHookPolicy.TIMEOUT_MS]; the command text is never logged and
 *    never written to disk beyond the user's own preferences.
 *  - Automatic fires record no output anywhere; output is only returned
 *    synchronously to the settings page for the explicit "run now" button.
 */
object LifecycleHooks {

    private const val PREFS = "lifecycle_hooks_prefs"
    private const val KEY_START = "command_start"
    private const val KEY_END = "command_end"
    private const val KEY_RESPONSE = "command_response"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTHORIZED = "authorized"

    @Volatile
    private var appContext: Context? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * In-memory only: the last automatic-fire outcome, for diagnostics. Holds
     * no command text and is gone on process death.
     */
    @Volatile
    var lastAutomaticStatus: String? = null
        private set

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Called once from MinisApp so context-free callers can fire safely. */
    fun prime(context: Context) {
        appContext = context.applicationContext
    }

    fun config(context: Context): LifecycleHookPolicy.Config {
        val p = prefs(context)
        return LifecycleHookPolicy.Config(
            startCommand = p.getString(KEY_START, "").orEmpty(),
            endCommand = p.getString(KEY_END, "").orEmpty(),
            enabled = p.getBoolean(KEY_ENABLED, false),
            authorized = p.getBoolean(KEY_AUTHORIZED, false),
            responseCommand = p.getString(KEY_RESPONSE, "").orEmpty(),
        )
    }

    /**
     * Save both commands. Any change to either command — or a disabled switch —
     * clears the authorization flag so the user has to confirm again.
     */
    fun setCommands(
        context: Context,
        startCommand: String,
        endCommand: String,
        enabled: Boolean,
        responseCommand: String = config(context).responseCommand,
    ) {
        val old = config(context)
        val changed = old.startCommand != startCommand || old.endCommand != endCommand ||
            old.responseCommand != responseCommand
        prefs(context).edit()
            .putString(KEY_START, startCommand)
            .putString(KEY_END, endCommand)
            .putString(KEY_RESPONSE, responseCommand)
            .putBoolean(KEY_ENABLED, enabled)
            .putBoolean(KEY_AUTHORIZED, if (changed || !enabled) false else old.authorized)
            .apply()
    }

    fun setAuthorized(context: Context, authorized: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTHORIZED, authorized).apply()
    }

    /**
     * Execute [event]'s command right now and return the bounded, redacted
     * output. Used by the settings page's explicit "run now" button and by
     * [fire]; returns a safe status when nothing was run.
     * Never throws.
     */
    suspend fun runNow(context: Context, event: LifecycleHookPolicy.Event): String {
        val cfg = config(context)
        if (!LifecycleHookPolicy.shouldFire(cfg, event)) {
            return "skipped: hooks are off or not authorized"
        }
        val command = LifecycleHookPolicy.commandFor(cfg, event)
        return try {
            val result = com.openminis.app.sandbox.ShellExecutor.execute(
                context = context,
                command = command,
                timeout = LifecycleHookPolicy.TIMEOUT_MS,
                environment = mapOf(
                    "MINIS_HOOK_EVENT" to event.wire,
                ),
            )
            "exit ${result.exitCode} in ${result.durationMs}ms\n" +
                LifecycleHookPolicy.redactOutput(result.output).ifEmpty { "(no output)" }
        } catch (t: Throwable) {
            // Generic message only: a sandbox failure must not echo the command.
            "not run: " + (t::class.simpleName ?: "error")
        }
    }

    /**
     * Fire-and-forget entry used by the two lifecycle trigger points.
     * Context-free and exception-free by construction.
     */
    fun fire(event: LifecycleHookPolicy.Event) {
        val ctx = appContext ?: return
        val cfg = runCatching { config(ctx) }.getOrNull() ?: return
        if (!LifecycleHookPolicy.shouldFire(cfg, event)) return
        scope.launch {
            val status = runCatching { runNow(ctx, event) }
                .getOrElse { "not run" }
            lastAutomaticStatus = "${event.wire}: " + LifecycleHookPolicy.redactOutput(status, 160)
        }
    }
}
