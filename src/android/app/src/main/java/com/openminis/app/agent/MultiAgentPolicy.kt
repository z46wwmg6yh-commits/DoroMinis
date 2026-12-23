package com.openminis.app.agent

import com.openminis.app.agent.jobs.SubAgentModelChoice

/**
 * [Doro fusion / Ultra multi-agent] Pure policy for the four settings the
 * page exposes. No Android, no I/O — the parts that can be unit-tested.
 *
 * Each value here maps to something the host ALREADY does, or to a gate that
 * is enforced on the real dispatch path (see [com.openminis.app.agent.jobs.MultiAgentDispatch]):
 *  - child job concurrency: [com.openminis.app.data.RuntimeLimitsPrefs], applied to
 *    AgentJobRegistry.maxConcurrentChildJobsPerParent (same source of truth as
 *    the Runtime limits page);
 *  - sub agent turn cap: HelperConfig.maxTurns, which the loop and the brief
 *    both read;
 *  - default model tier: consulted only for an Auto sub agent, where the model
 *    would otherwise pick model_choice itself;
 *  - dispatch confirmation: a real UserAsk confirm card before any child starts.
 */
object MultiAgentPolicy {

    const val MIN_TURNS = 3
    const val MAX_TURNS = 500
    const val DEFAULT_TURNS = 500

    const val MIN_CHILD_JOBS = 1
    const val MAX_CHILD_JOBS = 6

    /** Stored value meaning "let the delegating model choose". */
    const val CHOICE_AUTO = "auto"

    fun clampTurns(n: Int): Int = n.coerceIn(MIN_TURNS, MAX_TURNS)

    /** Parse a typed turn cap. Null = not a number or out of range. */
    fun parseTurns(raw: String?): Int? {
        val n = raw?.trim()?.toIntOrNull() ?: return null
        return if (n in MIN_TURNS..MAX_TURNS) n else null
    }

    fun clampChildJobs(n: Int): Int = n.coerceIn(MIN_CHILD_JOBS, MAX_CHILD_JOBS)

    fun parseChildJobs(raw: String?): Int? {
        val n = raw?.trim()?.toIntOrNull() ?: return null
        return if (n in MIN_CHILD_JOBS..MAX_CHILD_JOBS) n else null
    }

    /** Stored preference -> forced choice. Null = auto (defer to the model). */
    fun choiceFromPref(raw: String?): SubAgentModelChoice? = when (raw?.trim()?.lowercase()) {
        "default_model" -> SubAgentModelChoice.DEFAULT_MODEL
        "sub_model" -> SubAgentModelChoice.SUB_MODEL
        "same_as_me" -> SubAgentModelChoice.SAME_AS_PARENT
        else -> null
    }

    fun choiceToPref(choice: SubAgentModelChoice?): String = when (choice) {
        null -> CHOICE_AUTO
        SubAgentModelChoice.DEFAULT_MODEL -> "default_model"
        SubAgentModelChoice.SUB_MODEL -> "sub_model"
        SubAgentModelChoice.SAME_AS_PARENT -> "same_as_me"
    }

    /**
     * What the dispatcher should use. A pinned Model Group on the definition
     * still outranks this entirely (the resolver is called with the pinned id
     * first), so this only settles the Auto case.
     */
    fun effectiveChoice(pref: String?, modelChoice: SubAgentModelChoice): SubAgentModelChoice =
        choiceFromPref(pref) ?: modelChoice

    /**
     * Whether the dispatch path must show a confirmation card now.
     *
     * A delegation re-entering from the queue was already confirmed when the
     * model first asked, so it is never asked twice.
     */
    fun confirmRequired(spawnConfirm: Boolean, fromQueue: Boolean): Boolean =
        spawnConfirm && !fromQueue
}
