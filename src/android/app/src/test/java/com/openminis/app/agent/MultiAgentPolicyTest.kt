package com.openminis.app.agent

import com.openminis.app.agent.jobs.SubAgentModelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra multi-agent] Pure JVM tests — DECLARED ONLY, not run
 * this round. They pin the parsing, clamping and the confirmation rule that
 * the real dispatch path relies on.
 */
class MultiAgentPolicyTest {

    @Test
    fun turnCapAcceptsOnlyInRangeIntegers() {
        assertEquals(3, MultiAgentPolicy.parseTurns("3"))
        assertEquals(500, MultiAgentPolicy.parseTurns(" 500 "))
        assertNull(MultiAgentPolicy.parseTurns("2"))
        assertNull(MultiAgentPolicy.parseTurns("501"))
        assertNull(MultiAgentPolicy.parseTurns("many"))
        assertNull(MultiAgentPolicy.parseTurns(null))
    }

    @Test
    fun clampKeepsTurnsInsideTheRange() {
        assertEquals(3, MultiAgentPolicy.clampTurns(0))
        assertEquals(500, MultiAgentPolicy.clampTurns(9999))
        assertEquals(42, MultiAgentPolicy.clampTurns(42))
    }

    @Test
    fun childJobsAcceptOneToSix() {
        assertEquals(1, MultiAgentPolicy.parseChildJobs("1"))
        assertEquals(6, MultiAgentPolicy.parseChildJobs("6"))
        assertNull(MultiAgentPolicy.parseChildJobs("0"))
        assertNull(MultiAgentPolicy.parseChildJobs("7"))
        assertEquals(6, MultiAgentPolicy.clampChildJobs(99))
    }

    @Test
    fun autoPrefDefersToTheModelsChoice() {
        assertNull(MultiAgentPolicy.choiceFromPref("auto"))
        assertNull(MultiAgentPolicy.choiceFromPref(null))
        assertNull(MultiAgentPolicy.choiceFromPref("garbage"))
        assertEquals(
            SubAgentModelChoice.SUB_MODEL,
            MultiAgentPolicy.effectiveChoice("auto", SubAgentModelChoice.SUB_MODEL),
        )
    }

    @Test
    fun forcedPrefOverridesOnlyTheModelsChoice() {
        assertEquals(
            SubAgentModelChoice.DEFAULT_MODEL,
            MultiAgentPolicy.effectiveChoice("default_model", SubAgentModelChoice.SAME_AS_PARENT),
        )
        assertEquals(
            SubAgentModelChoice.SAME_AS_PARENT,
            MultiAgentPolicy.effectiveChoice("same_as_me", SubAgentModelChoice.SUB_MODEL),
        )
    }

    @Test
    fun choiceRoundTripsThroughThePrefString() {
        for (c in listOf(
            null,
            SubAgentModelChoice.SAME_AS_PARENT,
            SubAgentModelChoice.DEFAULT_MODEL,
            SubAgentModelChoice.SUB_MODEL,
        )) {
            assertEquals(c, MultiAgentPolicy.choiceFromPref(MultiAgentPolicy.choiceToPref(c)))
        }
    }

    @Test
    fun confirmationOnlyWhenSwitchedOnAndNotAQueuedReentry() {
        assertFalse(MultiAgentPolicy.confirmRequired(spawnConfirm = false, fromQueue = false))
        assertTrue(MultiAgentPolicy.confirmRequired(spawnConfirm = true, fromQueue = false))
        assertFalse(MultiAgentPolicy.confirmRequired(spawnConfirm = true, fromQueue = true))
    }
}
