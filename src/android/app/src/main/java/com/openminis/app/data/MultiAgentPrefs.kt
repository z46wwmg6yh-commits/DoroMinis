package com.openminis.app.data

import android.content.Context
import com.openminis.app.agent.MultiAgentPolicy
import com.openminis.app.agent.jobs.AgentJobRegistry
import com.openminis.app.agent.jobs.SubAgentModelChoice

/**
 * [Doro fusion / Ultra multi-agent] Persisted multi-agent settings.
 *
 * One SharedPreferences file, no Room table, no DB version bump. Defaults keep
 * the host behaviour exactly as it shipped:
 *  - turn cap 500 (= AgentLoopLimits.MAX_AGENT_TURNS, what HelperRunner uses);
 *  - model tier AUTO (the delegating model picks model_choice, as before);
 *  - dispatch confirmation OFF (a card per delegation would be a behaviour
 *    change nobody asked for until the user switches it on).
 *
 * The child-job concurrency limit is NOT duplicated here: it stays in
 * [RuntimeLimitsPrefs] and this object only forwards writes to it, so the two
 * pages cannot disagree.
 */
object MultiAgentPrefs {
    private const val PREFS = "multi_agent_prefs"
    private const val KEY_TURNS = "subagent_max_turns"
    private const val KEY_CHOICE = "subagent_default_model_choice"
    private const val KEY_CONFIRM = "spawn_confirm"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Hard tool-round ceiling for a sub agent run. */
    fun maxTurns(context: Context): Int =
        MultiAgentPolicy.clampTurns(
            runCatching { prefs(context).getInt(KEY_TURNS, MultiAgentPolicy.DEFAULT_TURNS) }
                .getOrDefault(MultiAgentPolicy.DEFAULT_TURNS),
        )

    fun setMaxTurns(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_TURNS, MultiAgentPolicy.clampTurns(value)).apply()
    }

    /** Stored wire string: "auto" or one of the SubAgentModelChoice wires. */
    fun defaultModelChoice(context: Context): String =
        MultiAgentPolicy.choiceToPref(
            MultiAgentPolicy.choiceFromPref(
                runCatching { prefs(context).getString(KEY_CHOICE, MultiAgentPolicy.CHOICE_AUTO) }
                    .getOrNull(),
            ),
        )

    fun setDefaultModelChoice(context: Context, choice: SubAgentModelChoice?) {
        prefs(context).edit()
            .putString(KEY_CHOICE, MultiAgentPolicy.choiceToPref(choice))
            .apply()
    }

    /** Ask the user before a sub agent starts. Off by default. */
    fun spawnConfirm(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_CONFIRM, false) }.getOrDefault(false)

    fun setSpawnConfirm(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CONFIRM, enabled).apply()
    }

    // [Doro fusion / Ultra model slots] Ordered model-group ids sub agents
    // without a pinned group rotate through, one slot per running child job.
    private const val KEY_SLOTS = "subagent_model_slots"

    fun modelSlots(context: Context): List<String> {
        val raw = runCatching { prefs(context).getString(KEY_SLOTS, null) }.getOrNull()
        return runCatching { com.openminis.app.agent.ModelSlotPolicy.decode(raw) }.getOrDefault(emptyList())
    }

    fun setModelSlots(context: Context, slots: List<String>) {
        prefs(context).edit()
            .putString(KEY_SLOTS, com.openminis.app.agent.ModelSlotPolicy.encode(slots))
            .apply()
    }

    /** Child-job concurrency, shared with Runtime limits (same pref key). */
    fun maxChildJobs(context: Context): Int = RuntimeLimitsPrefs.maxChildJobs(context)

    fun setMaxChildJobs(context: Context, value: Int) {
        RuntimeLimitsPrefs.setMaxChildJobs(context, value)
        // Take effect now, not after the next process start.
        AgentJobRegistry.setUserMaxConcurrentChildJobs(MultiAgentPolicy.clampChildJobs(value))
    }
}
