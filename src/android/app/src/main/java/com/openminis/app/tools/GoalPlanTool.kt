package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.goal.GoalPlan
import com.openminis.app.goal.GoalPlanPolicy
import com.openminis.app.goal.GoalPlanStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra] Explicit goal plan tool: set / get / step / clear the
 * plan for THIS conversation.
 *
 * Honest scope, stated in the description the model actually receives:
 *  - it only writes a local note (SharedPreferences) for the current session;
 *  - it never schedules, never continues the conversation by itself and never
 *    runs anything listed in the plan;
 *  - it does not verify anything: `marked_done` records what the model claims,
 *    so the model must only mark a step after a real tool result in this
 *    conversation shows it finished, and must still report what was verified.
 *
 * Gated by [AgentToolSwitch.GOAL] (off by default) in both the schema and the
 * dispatcher, so an untouched install never sees it.
 */
object GoalPlanTool {
    const val NAME = "goal_plan"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Keep a short goal plan for THIS conversation as a local note: " +
            "a one-line objective plus up to ${GoalPlanPolicy.MAX_STEPS} steps. " +
            "Actions: set (objective + steps, replaces the plan), get (read it back), " +
            "step (mark one step done/undone by 1-based index), clear. " +
            "This tool only stores and returns text. It does NOT schedule or continue anything " +
            "by itself, it does NOT execute any step, and it does NOT verify completion: " +
            "a marked step is only your claim. Only mark a step done when a real tool result " +
            "in this conversation shows it finished, and still tell the user what was actually " +
            "checked instead of claiming the whole goal is complete.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary."),
            "action" to AgentToolParam(
                "string",
                "set | get | step | clear",
                enumValues = listOf("set", "get", "step", "clear"),
            ),
            "objective" to AgentToolParam("string", "One-line goal; required for set."),
            "steps" to AgentToolParam(
                "array",
                "Ordered step texts; required for set (1 to ${GoalPlanPolicy.MAX_STEPS}).",
                items = AgentToolParam("string", "One step."),
            ),
            "index" to AgentToolParam("integer", "1-based step number; required for step."),
            "done" to AgentToolParam("boolean", "true to mark done, false to clear the mark (for step)."),
        ),
        required = listOf("action"),
        propertyOrdering = listOf("action", "objective", "steps", "index", "done", "tool_title"),
    )

    fun execute(context: Context, sessionId: String, argsJson: String): ToolExecutionResult {
        if (!AgentToolSwitch.GOAL.isEnabled(context)) {
            return ToolExecutionResult("goal_plan is disabled in Settings → Goal plan.", false)
        }
        val args = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Error: invalid arguments", false)
        val action = args.optString("action", "").trim().lowercase()
        val sid = sessionId.trim()
        if (sid.isEmpty()) {
            return ToolExecutionResult(
                "Error: there is no active conversation to attach a goal plan to.",
                false,
            )
        }
        val now = System.currentTimeMillis()
        return when (action) {
            "get" -> {
                val plan = GoalPlanStore.load(context, sid)
                ToolExecutionResult(render(plan, "Plan loaded."), true)
            }
            "set" -> {
                val steps = parseSteps(args.opt("steps"))
                val out = GoalPlanPolicy.build(
                    sessionId = sid,
                    objectiveRaw = args.optString("objective", ""),
                    stepsRaw = steps,
                    nowMs = now,
                    existing = GoalPlanStore.load(context, sid),
                )
                val plan = out.plan
                if (plan == null) {
                    ToolExecutionResult("Error: goal plan not saved (${errorText(out.error)}).", false)
                } else {
                    GoalPlanStore.save(context, plan)
                    ToolExecutionResult(render(plan, "Plan saved locally."), true)
                }
            }
            "step" -> {
                val plan = GoalPlanStore.load(context, sid)
                if (plan == null) {
                    ToolExecutionResult("Error: no goal plan stored for this conversation yet.", false)
                } else {
                    val index = parseIndex(args.opt("index"))
                    if (index == null) {
                        ToolExecutionResult("Error: `index` must be a 1-based step number.", false)
                    } else {
                        val out = GoalPlanPolicy.markStep(
                            plan = plan,
                            index = index,
                            done = args.optBoolean("done", true),
                            nowMs = now,
                        )
                        val next = out.plan
                        if (next == null) {
                            ToolExecutionResult(
                                "Error: goal plan not changed (${errorText(out.error)}).",
                                false,
                            )
                        } else {
                            GoalPlanStore.save(context, next)
                            ToolExecutionResult(render(next, "Step mark recorded locally."), true)
                        }
                    }
                }
            }
            "clear" -> {
                GoalPlanStore.clear(context, sid)
                ToolExecutionResult(
                    JSONObject()
                        .put("cleared", true)
                        .put("note", "The local goal note for this conversation was removed.")
                        .toString(),
                    true,
                )
            }
            else -> ToolExecutionResult(
                "Error: `action` must be one of set, get, step, clear.",
                false,
            )
        }
    }

    /** Accepts a real array or newline-separated text; anything else is empty. */
    private fun parseSteps(raw: Any?): List<String> = when (raw) {
        is JSONArray -> (0 until raw.length()).mapNotNull { i ->
            raw.optString(i, "").trim().takeIf { it.isNotEmpty() }
        }
        is String -> raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    private fun parseIndex(raw: Any?): Int? = when (raw) {
        is Int -> raw
        is Long -> raw.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
        is String -> raw.trim().toIntOrNull()
        else -> null
    }

    private fun errorText(e: GoalPlanPolicy.Error?): String = when (e) {
        GoalPlanPolicy.Error.SESSION_MISSING -> "no active conversation"
        GoalPlanPolicy.Error.OBJECTIVE_EMPTY -> "objective is required"
        GoalPlanPolicy.Error.OBJECTIVE_TOO_LONG -> "objective is too long"
        GoalPlanPolicy.Error.NO_STEPS -> "at least one step is required"
        GoalPlanPolicy.Error.TOO_MANY_STEPS -> "too many steps (max ${GoalPlanPolicy.MAX_STEPS})"
        GoalPlanPolicy.Error.STEP_TOO_LONG -> "a step is too long"
        GoalPlanPolicy.Error.STEP_INDEX_OUT_OF_RANGE -> "index is out of range"
        null -> "invalid plan"
    }

    /** JSON the model and the transcript both see; says plainly what was NOT done. */
    private fun render(plan: GoalPlan?, message: String): String {
        val obj = JSONObject()
        obj.put("message", message)
        obj.put("persistedLocally", true)
        obj.put("executed", false)
        obj.put("verified", false)
        obj.put("autoContinuation", false)
        if (plan != null) {
            obj.put("objective", plan.objective)
            obj.put("progress", GoalPlanPolicy.progress(plan))
            val steps = JSONArray()
            for (s in plan.steps) {
                steps.put(
                    JSONObject()
                        .put("index", s.id.removePrefix("s").toIntOrNull() ?: 0)
                        .put("text", s.text)
                        .put("markedDone", s.markedDone),
                )
            }
            obj.put("steps", steps)
            obj.put("note", "Local note for this conversation only. Nothing was run, no step is " +
                "verified and nothing continues automatically; a marked step is only your claim.")
        } else {
            obj.put("objective", JSONObject.NULL)
            obj.put("steps", JSONArray())
            obj.put("note", "No goal plan is stored for this conversation.")
        }
        return obj.toString()
    }
}
