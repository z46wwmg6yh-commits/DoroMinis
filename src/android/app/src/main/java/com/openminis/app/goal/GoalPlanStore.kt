package com.openminis.app.goal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra] Local persistence for goal plans: one SharedPreferences
 * string, no Room table, no DB version bump, no migration, no service.
 *
 * Deliberate boundaries:
 *  - this object only stores and reads text the user or the model wrote;
 *  - it never schedules anything, never continues a turn, never verifies a
 *    step and never flips a mark;
 *  - an entry that no longer parses is dropped on load rather than repaired
 *    into something nobody wrote.
 */
object GoalPlanStore {

    private const val PREFS = "goal_plan_prefs"
    private const val KEY_PLANS = "plans_v1"

    /** Upper bound on stored conversations; the least recently updated is dropped. */
    const val MAX_PLANS = 32

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadAll(context: Context): Map<String, GoalPlan> =
        decode(runCatching { prefs(context).getString(KEY_PLANS, null) }.getOrNull())

    fun load(context: Context, sessionId: String): GoalPlan? = loadAll(context)[sessionId]

    /** Store one plan, evicting the least recently updated conversation past the cap. */
    fun save(context: Context, plan: GoalPlan) {
        val next = loadAll(context).toMutableMap()
        next[plan.sessionId] = plan
        while (next.size > MAX_PLANS) {
            val oldest = next.values.minByOrNull { it.updatedAtMs } ?: break
            next.remove(oldest.sessionId)
        }
        write(context, next)
    }

    fun clear(context: Context, sessionId: String) {
        val next = loadAll(context).toMutableMap()
        if (next.remove(sessionId) != null) write(context, next)
    }

    fun clearAll(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_PLANS).apply() }
    }

    private fun write(context: Context, plans: Map<String, GoalPlan>) {
        runCatching {
            prefs(context).edit().putString(KEY_PLANS, encode(plans.values)).apply()
        }
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encode(plans: Collection<GoalPlan>): String {
        val arr = JSONArray()
        for (p in plans.sortedBy { it.updatedAtMs }) {
            val steps = JSONArray()
            for (s in p.steps) {
                steps.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("text", s.text)
                        .put("markedDone", s.markedDone),
                )
            }
            arr.put(
                JSONObject()
                    .put("sessionId", p.sessionId)
                    .put("objective", p.objective)
                    .put("steps", steps)
                    .put("createdAtMs", p.createdAtMs)
                    .put("updatedAtMs", p.updatedAtMs),
            )
        }
        return arr.toString()
    }

    internal fun decode(raw: String?): Map<String, GoalPlan> {
        if (raw.isNullOrBlank()) return emptyMap()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, GoalPlan>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sessionId = o.optString("sessionId", "").trim().take(128)
            val objective = o.optString("objective", "").trim()
            if (sessionId.isEmpty() || objective.isEmpty()) continue
            if (objective.length > GoalPlanPolicy.MAX_OBJECTIVE) continue
            val stepArr = o.optJSONArray("steps") ?: continue
            val steps = ArrayList<GoalStep>(stepArr.length().coerceAtMost(GoalPlanPolicy.MAX_STEPS))
            for (j in 0 until stepArr.length()) {
                if (steps.size >= GoalPlanPolicy.MAX_STEPS) break
                val so = stepArr.optJSONObject(j) ?: continue
                val text = so.optString("text", "").trim()
                if (text.isEmpty() || text.length > GoalPlanPolicy.MAX_STEP_TEXT) continue
                steps.add(
                    GoalStep(
                        id = so.optString("id", "s" + (steps.size + 1)).take(8),
                        text = text,
                        markedDone = so.optBoolean("markedDone", false),
                    ),
                )
            }
            if (steps.isEmpty()) continue
            out[sessionId] = GoalPlan(
                sessionId = sessionId,
                objective = objective,
                steps = steps,
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
        }
        return out
    }
}
