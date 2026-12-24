package com.openminis.app.goal

/**
 * [Doro fusion / Ultra] Local goal plan — a note the user and the model keep in
 * this conversation. There is NO scheduler, NO automatic continuation and NO
 * verification: a step is only a text line plus a boolean the model claimed,
 * and the store never flips that boolean on its own.
 */
data class GoalStep(
    val id: String,
    val text: String,
    val markedDone: Boolean = false,
)

data class GoalPlan(
    val sessionId: String,
    val objective: String,
    val steps: List<GoalStep>,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/**
 * Pure rules for the goal plan: no Android, no I/O, unit-testable.
 *
 * Limits are small on purpose — a goal plan is a short checklist, not a
 * document store, and every value is bounded so a replayed or runaway model
 * call cannot grow the local file without limit.
 */
object GoalPlanPolicy {

    const val MAX_OBJECTIVE = 500
    const val MAX_STEPS = 12
    const val MAX_STEP_TEXT = 200

    /** Overall cap on the injected goal-plan prompt fragment. */
    const val MAX_PROMPT_CHARS = 1600

    /**
     * Plain-text fragment shown to the model for the conversation's saved goal
     * plan, or null when there is no plan. Pure; the text is the user's/model's
     * own note — no verification is implied, and a done mark is only a claim.
     */
    fun promptFragment(plan: GoalPlan?): String? {
        if (plan == null) return null
        val objective = plan.objective.trim()
        if (objective.isEmpty()) return null
        val b = StringBuilder()
        b.append("Goal plan for this conversation (local note; not auto-verified):\n")
        b.append("Objective: ").append(objective.take(MAX_OBJECTIVE)).append("\n")
        if (plan.steps.isNotEmpty()) {
            b.append("Steps:\n")
            plan.steps.take(MAX_STEPS).forEachIndexed { i, st ->
                val mark = if (st.markedDone) "x" else " "
                b.append(i + 1).append(". [").append(mark).append("] ")
                    .append(st.text.trim().take(MAX_STEP_TEXT)).append("\n")
            }
        }
        b.append("Use the goal_plan tool to update this note; only mark a step done after a real result shows it finished.")
        val out = b.toString()
        return if (out.length <= MAX_PROMPT_CHARS) out else out.take(MAX_PROMPT_CHARS - 1) + "…"
    }

    enum class Error {
        SESSION_MISSING,
        OBJECTIVE_EMPTY,
        OBJECTIVE_TOO_LONG,
        NO_STEPS,
        TOO_MANY_STEPS,
        STEP_TOO_LONG,
        STEP_INDEX_OUT_OF_RANGE,
    }

    data class Outcome(val plan: GoalPlan? = null, val error: Error? = null) {
        val ok: Boolean get() = error == null && plan != null
    }

    /**
     * Build (or replace) a plan for one session. A step keeps its done mark
     * only when it sits at the same position with the exact same text, so
     * rewording a step clears the mark instead of inheriting a claim that was
     * made about different work.
     */
    fun build(
        sessionId: String,
        objectiveRaw: String,
        stepsRaw: List<String>,
        nowMs: Long,
        existing: GoalPlan? = null,
    ): Outcome {
        val sid = sessionId.trim()
        if (sid.isEmpty()) return Outcome(error = Error.SESSION_MISSING)
        val objective = objectiveRaw.trim()
        if (objective.isEmpty()) return Outcome(error = Error.OBJECTIVE_EMPTY)
        if (objective.length > MAX_OBJECTIVE) return Outcome(error = Error.OBJECTIVE_TOO_LONG)
        val steps = stepsRaw.map { it.trim() }.filter { it.isNotEmpty() }
        if (steps.isEmpty()) return Outcome(error = Error.NO_STEPS)
        if (steps.size > MAX_STEPS) return Outcome(error = Error.TOO_MANY_STEPS)
        if (steps.any { it.length > MAX_STEP_TEXT }) return Outcome(error = Error.STEP_TOO_LONG)
        val old = existing?.steps.orEmpty()
        val next = steps.mapIndexed { i, text ->
            val kept = old.getOrNull(i)?.let { it.text == text && it.markedDone } ?: false
            GoalStep(id = "s" + (i + 1), text = text, markedDone = kept)
        }
        return Outcome(
            plan = GoalPlan(
                sessionId = sid,
                objective = objective,
                steps = next,
                createdAtMs = existing?.createdAtMs ?: nowMs,
                updatedAtMs = nowMs,
            ),
        )
    }

    /** Set a step mark. [index] is 1-based, as the tool exposes it. */
    fun markStep(plan: GoalPlan, index: Int, done: Boolean, nowMs: Long): Outcome {
        if (index < 1 || index > plan.steps.size) return Outcome(error = Error.STEP_INDEX_OUT_OF_RANGE)
        val steps = plan.steps.mapIndexed { i, step ->
            if (i == index - 1) step.copy(markedDone = done) else step
        }
        return Outcome(plan = plan.copy(steps = steps, updatedAtMs = nowMs))
    }

    /** How many steps the model has marked, e.g. "2/4 marked (unverified)". */
    fun progress(plan: GoalPlan): String {
        val done = plan.steps.count { it.markedDone }
        return "$done/" + plan.steps.size
    }

    fun isValid(plan: GoalPlan): Boolean =
        build(plan.sessionId, plan.objective, plan.steps.map { it.text }, plan.updatedAtMs).ok
}
