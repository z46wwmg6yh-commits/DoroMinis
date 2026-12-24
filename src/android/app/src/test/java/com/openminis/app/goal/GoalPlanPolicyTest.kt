package com.openminis.app.goal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra goal plan] Pure JVM tests — DECLARED ONLY, not run this
 * round. They pin the storage rules: a plan is bounded, a reworded step never
 * inherits a done mark, and the store only ever reads back what was written.
 */
class GoalPlanPolicyTest {

    @Test
    fun `build trims, drops blank steps and keeps creation time`() {
        val first = GoalPlanPolicy.build(
            sessionId = " s1 ",
            objectiveRaw = "  Ship the batch  ",
            stepsRaw = listOf(" one ", "", "  ", "two"),
            nowMs = 1_000L,
        )
        assertTrue(first.ok)
        val plan = first.plan!!
        assertEquals("s1", plan.sessionId)
        assertEquals("Ship the batch", plan.objective)
        assertEquals(listOf("one", "two"), plan.steps.map { it.text })
        assertEquals(1_000L, plan.createdAtMs)
        val rebuilt = GoalPlanPolicy.build("s1", "new goal", listOf("x"), 2_000L, existing = plan).plan!!
        assertEquals("the first creation time stays", 1_000L, rebuilt.createdAtMs)
        assertEquals(2_000L, rebuilt.updatedAtMs)
    }

    @Test
    fun `build rejects invalid input`() {
        assertEquals(
            GoalPlanPolicy.Error.SESSION_MISSING,
            GoalPlanPolicy.build("  ", "goal", listOf("a"), 1L).error,
        )
        assertEquals(
            GoalPlanPolicy.Error.OBJECTIVE_EMPTY,
            GoalPlanPolicy.build("s", "   ", listOf("a"), 1L).error,
        )
        assertEquals(
            GoalPlanPolicy.Error.OBJECTIVE_TOO_LONG,
            GoalPlanPolicy.build("s", "x".repeat(GoalPlanPolicy.MAX_OBJECTIVE + 1), listOf("a"), 1L).error,
        )
        assertEquals(
            GoalPlanPolicy.Error.NO_STEPS,
            GoalPlanPolicy.build("s", "goal", listOf("", "  "), 1L).error,
        )
        assertEquals(
            GoalPlanPolicy.Error.TOO_MANY_STEPS,
            GoalPlanPolicy.build("s", "goal", (1..GoalPlanPolicy.MAX_STEPS + 1).map { "s$it" }, 1L).error,
        )
        assertEquals(
            GoalPlanPolicy.Error.STEP_TOO_LONG,
            GoalPlanPolicy.build("s", "goal", listOf("x".repeat(GoalPlanPolicy.MAX_STEP_TEXT + 1)), 1L).error,
        )
    }

    @Test
    fun `a mark survives only when the step text is unchanged at the same position`() {
        val plan = GoalPlanPolicy.build("s", "goal", listOf("a", "b"), 1L).plan!!
        val marked = GoalPlanPolicy.markStep(plan, 2, true, 2L).plan!!
        assertTrue(marked.steps[1].markedDone)
        val same = GoalPlanPolicy.build("s", "goal", listOf("a", "b"), 3L, existing = marked).plan!!
        assertTrue("same text keeps the mark", same.steps[1].markedDone)
        val reworded = GoalPlanPolicy.build("s", "goal", listOf("a", "b2"), 4L, existing = marked).plan!!
        assertFalse("reworded step must not inherit a mark", reworded.steps[1].markedDone)
        val reordered = GoalPlanPolicy.build("s", "goal", listOf("b", "a"), 5L, existing = marked).plan!!
        assertFalse("moved step must not inherit a mark", reordered.steps[0].markedDone)
    }

    @Test
    fun `markStep is one based and rejects out of range`() {
        val plan = GoalPlanPolicy.build("s", "goal", listOf("a", "b"), 1L).plan!!
        assertEquals(GoalPlanPolicy.Error.STEP_INDEX_OUT_OF_RANGE, GoalPlanPolicy.markStep(plan, 0, true, 2L).error)
        assertEquals(GoalPlanPolicy.Error.STEP_INDEX_OUT_OF_RANGE, GoalPlanPolicy.markStep(plan, 3, true, 2L).error)
        val done = GoalPlanPolicy.markStep(plan, 1, true, 2L).plan!!
        assertEquals("1/2", GoalPlanPolicy.progress(done))
        val undone = GoalPlanPolicy.markStep(done, 1, false, 3L).plan!!
        assertEquals("0/2", GoalPlanPolicy.progress(undone))
    }

    @Test
    fun `store round trip keeps plans and drops entries that no longer parse`() {
        val plan = GoalPlanPolicy.markStep(
            GoalPlanPolicy.build("sess-a", "Do the thing", listOf("one", "two"), 10L).plan!!,
            index = 1,
            done = true,
            nowMs = 20L,
        ).plan!!
        val raw = GoalPlanStore.encode(listOf(plan))
        val back = GoalPlanStore.decode(raw)
        assertEquals(1, back.size)
        val loaded = back["sess-a"]!!
        assertEquals("Do the thing", loaded.objective)
        assertEquals(listOf("one", "two"), loaded.steps.map { it.text })
        assertTrue(loaded.steps[0].markedDone)
        assertEquals(20L, loaded.updatedAtMs)

        assertNull(GoalPlanPolicy.build(loaded.sessionId, loaded.objective, loaded.steps.map { it.text }, loaded.updatedAtMs).error)
        assertTrue(GoalPlanStore.decode(null).isEmpty())
        assertTrue(GoalPlanStore.decode("not json").isEmpty())
        assertTrue(
            "a blank objective entry is dropped, not repaired",
            GoalPlanStore.decode("""[{"sessionId":"s","objective":" ","steps":[{"id":"s1","text":"a"}]}]""").isEmpty(),
        )
        assertTrue(
            "an entry without usable steps is dropped",
            GoalPlanStore.decode("""[{"sessionId":"s","objective":"g","steps":[]}]""").isEmpty(),
        )
    }

    @Test
    fun promptFragmentIsNullWithoutAPlanAndFormatsStepsWithMarks() {
        assertNull(GoalPlanPolicy.promptFragment(null))
        val plan = GoalPlan(
            sessionId = "s1",
            objective = "Ship batch 33",
            steps = listOf(
                GoalStep(id = "s1", text = "wire plan injection", markedDone = true),
                GoalStep(id = "s2", text = "run cloud build", markedDone = false),
            ),
            createdAtMs = 1L,
            updatedAtMs = 2L,
        )
        val frag = GoalPlanPolicy.promptFragment(plan)
        assertTrue(frag != null)
        assertTrue(frag!!.contains("Objective: Ship batch 33"))
        assertTrue(frag.contains("1. [x] wire plan injection"))
        assertTrue(frag.contains("2. [ ] run cloud build"))
        assertTrue(frag.length <= GoalPlanPolicy.MAX_PROMPT_CHARS)
    }
}
