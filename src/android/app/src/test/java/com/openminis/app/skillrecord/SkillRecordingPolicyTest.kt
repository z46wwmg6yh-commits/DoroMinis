package com.openminis.app.skillrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra skill recording] Pure JVM tests — DECLARED ONLY, not
 * run this round.
 *
 * They pin the policy half: OFF by default with an empty allowlist, strict
 * decode, package allowlist validation, the fail-closed record / replay
 * decisions, step sanitation and the duration estimate. No test records or
 * replays anything: there is nothing to record or replay.
 */
class SkillRecordingPolicyTest {

    private val enabledListed = SkillRecordingPolicy.Policy(
        enabled = true,
        packages = setOf("com.example.app"),
    )

    @Test
    fun defaultPolicyIsOffWithEmptyAllowlistAndBlocksEverything() {
        val policy = SkillRecordingPolicy.Policy()
        assertFalse(policy.enabled)
        assertTrue(policy.packages.isEmpty())
        assertEquals(SkillRecordingPolicy.MAX_STEPS, policy.maxSteps)
        assertEquals(SkillRecordingPolicy.DEFAULT_TIMEOUT_MS, policy.stepTimeoutMs)

        val decision = SkillRecordingPolicy.canRecord(policy, "com.example.app")
        assertFalse(decision.allowed)
        assertTrue(decision.blockers.contains(SkillRecordingPolicy.Blocker.DISABLED))
        assertTrue(decision.blockers.contains(SkillRecordingPolicy.Blocker.EMPTY_ALLOWLIST))
        assertTrue(decision.blockers.contains(SkillRecordingPolicy.Blocker.PACKAGE_NOT_ALLOWED))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val policy = SkillRecordingPolicy.Policy(
            enabled = true,
            packages = setOf("com.example.app", "org.example.notes"),
            maxSteps = 12,
            stepTimeoutMs = 2500,
        )
        val decoded = SkillRecordingPolicy.decode(SkillRecordingPolicy.encode(policy))
        assertNotNull(decoded)
        val decodedOk = decoded!!
        assertEquals(true, decodedOk.enabled)
        assertEquals(setOf("com.example.app", "org.example.notes"), decodedOk.packages)
        assertEquals(12, decodedOk.maxSteps)
        assertEquals(2500, decodedOk.stepTimeoutMs)
    }

    @Test
    fun decodeDropsBadRecords() {
        assertNull(SkillRecordingPolicy.decode(null))
        assertNull(SkillRecordingPolicy.decode("   "))
        assertNull(SkillRecordingPolicy.decode("not json"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":2,\"enabled\":true,\"max_steps\":40,\"step_timeout_ms\":5000,\"packages\":[]}"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":1,\"enabled\":true,\"packages\":[]}"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":1,\"enabled\":true,\"max_steps\":0,\"step_timeout_ms\":5000,\"packages\":[]}"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":1,\"enabled\":true,\"max_steps\":41,\"step_timeout_ms\":5000,\"packages\":[]}"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":1,\"enabled\":true,\"max_steps\":40,\"step_timeout_ms\":499,\"packages\":[]}"))
        assertNull(SkillRecordingPolicy.decode("{\"v\":1,\"enabled\":true,\"max_steps\":40,\"step_timeout_ms\":15001,\"packages\":[]}"))
        val ok = SkillRecordingPolicy.decode(
            "{\"v\":1,\"enabled\":false,\"max_steps\":40,\"step_timeout_ms\":5000,\"packages\":[\"com.example.app\",\"bad name\",\"COM.Example.App\"]}",
        )
        assertNotNull(ok)
        assertEquals(setOf("com.example.app"), ok!!.packages)
        assertFalse(ok.enabled)
    }

    @Test
    fun packageValidationAndSanitising() {
        assertTrue(SkillRecordingPolicy.isAllowedPackage("com.example.app"))
        assertTrue(SkillRecordingPolicy.isAllowedPackage("  Com.Example.App  "))
        assertFalse(SkillRecordingPolicy.isAllowedPackage("nodots"))
        assertFalse(SkillRecordingPolicy.isAllowedPackage("com..example"))
        assertFalse(SkillRecordingPolicy.isAllowedPackage("com.example-app"))
        assertFalse(SkillRecordingPolicy.isAllowedPackage("com.example.app; rm -rf /"))
        assertFalse(SkillRecordingPolicy.isAllowedPackage(""))
        assertFalse(SkillRecordingPolicy.isAllowedPackage(null))

        val cleaned = SkillRecordingPolicy.sanitizePackages(
            listOf("com.a.b, com.c.d", "com.a.b", "invalid", "", "ORG.Example.Notes"),
        )
        assertEquals(setOf("com.a.b", "com.c.d", "org.example.notes"), cleaned)
        assertTrue(SkillRecordingPolicy.sanitizePackages(null).isEmpty())

        val many = (1..80).map { "com.app$it" }
        assertEquals(SkillRecordingPolicy.MAX_PACKAGES, SkillRecordingPolicy.sanitizePackages(many).size)
    }

    @Test
    fun canRecordRequiresEnabledAllowlistAndForeground() {
        val ok = SkillRecordingPolicy.canRecord(enabledListed, "com.example.app")
        assertTrue(ok.allowed)
        assertEquals("com.example.app", ok.foregroundPackage)
        assertTrue(ok.blockers.isEmpty())

        val off = SkillRecordingPolicy.canRecord(
            enabledListed.copy(enabled = false),
            "com.example.app",
        )
        assertFalse(off.allowed)
        assertEquals(listOf(SkillRecordingPolicy.Blocker.DISABLED), off.blockers)

        val other = SkillRecordingPolicy.canRecord(enabledListed, "com.other.app")
        assertFalse(other.allowed)
        assertEquals(listOf(SkillRecordingPolicy.Blocker.PACKAGE_NOT_ALLOWED), other.blockers)

        val noForeground = SkillRecordingPolicy.canRecord(enabledListed, null)
        assertFalse(noForeground.allowed)
        assertEquals(
            listOf(SkillRecordingPolicy.Blocker.NO_FOREGROUND_PACKAGE),
            noForeground.blockers,
        )

        val blankForeground = SkillRecordingPolicy.canRecord(enabledListed, "   ")
        assertFalse(blankForeground.allowed)
        assertTrue(
            blankForeground.blockers.contains(SkillRecordingPolicy.Blocker.NO_FOREGROUND_PACKAGE),
        )
    }

    @Test
    fun canReplayNeedsStepsAndRespectsTheCap() {
        val none = SkillRecordingPolicy.canReplay(enabledListed, "com.example.app", 0)
        assertFalse(none.allowed)
        assertEquals(listOf(SkillRecordingPolicy.Blocker.NO_STEPS), none.blockers)

        val atCap = SkillRecordingPolicy.canReplay(
            enabledListed,
            "com.example.app",
            SkillRecordingPolicy.MAX_STEPS,
        )
        assertTrue(atCap.allowed)
        assertTrue(atCap.blockers.isEmpty())

        val overCap = SkillRecordingPolicy.canReplay(
            enabledListed,
            "com.example.app",
            SkillRecordingPolicy.MAX_STEPS + 1,
        )
        assertFalse(overCap.allowed)
        assertEquals(listOf(SkillRecordingPolicy.Blocker.STEP_LIMIT), overCap.blockers)

        val small = enabledListed.copy(maxSteps = 3)
        assertTrue(SkillRecordingPolicy.canReplay(small, "com.example.app", 3).allowed)
        assertFalse(SkillRecordingPolicy.canReplay(small, "com.example.app", 4).allowed)
    }

    @Test
    fun canAddStepBoundary() {
        val policy = enabledListed.copy(maxSteps = 3)
        assertTrue(SkillRecordingPolicy.canAddStep(policy, 0))
        assertTrue(SkillRecordingPolicy.canAddStep(policy, 2))
        assertFalse(SkillRecordingPolicy.canAddStep(policy, 3))
        assertFalse(SkillRecordingPolicy.canAddStep(policy, 4))
        assertTrue(SkillRecordingPolicy.canAddStep(enabledListed, SkillRecordingPolicy.MAX_STEPS - 1))
        assertFalse(SkillRecordingPolicy.canAddStep(enabledListed, SkillRecordingPolicy.MAX_STEPS))
    }

    @Test
    fun sanitizeStepsTrimsClampsAndCaps() {
        val longLabel = "l".repeat(500)
        val longText = "t".repeat(500)
        val steps = listOf(
            SkillRecordingPolicy.Step(
                kind = SkillRecordingPolicy.StepKind.TAP,
                label = "  $longLabel  ",
                text = longText,
                timeoutMs = 1,
            ),
            SkillRecordingPolicy.Step(
                kind = SkillRecordingPolicy.StepKind.INPUT,
                text = "hello",
                timeoutMs = 999_999,
            ),
        )
        val cleaned = SkillRecordingPolicy.sanitizeSteps(steps)
        assertEquals(2, cleaned.size)
        assertEquals(SkillRecordingPolicy.MAX_LABEL_CHARS, cleaned[0].label.length)
        assertEquals(SkillRecordingPolicy.MAX_TEXT_CHARS, cleaned[0].text.length)
        assertEquals(SkillRecordingPolicy.MIN_TIMEOUT_MS, cleaned[0].timeoutMs)
        assertEquals(SkillRecordingPolicy.MAX_TIMEOUT_MS, cleaned[1].timeoutMs)
        assertEquals(SkillRecordingPolicy.StepKind.INPUT, cleaned[1].kind)

        val many = (1..80).map {
            SkillRecordingPolicy.Step(kind = SkillRecordingPolicy.StepKind.WAIT, timeoutMs = 5000)
        }
        assertEquals(SkillRecordingPolicy.MAX_STEPS, SkillRecordingPolicy.sanitizeSteps(many).size)
        assertTrue(SkillRecordingPolicy.sanitizeSteps(null).isEmpty())
    }

    @Test
    fun estimateDurationSumsClampedTimeouts() {
        assertEquals(0, SkillRecordingPolicy.estimateDurationMs(emptyList()))
        assertEquals(0, SkillRecordingPolicy.estimateDurationMs(null))
        val steps = listOf(
            SkillRecordingPolicy.Step(kind = SkillRecordingPolicy.StepKind.WAIT, timeoutMs = 1000),
            SkillRecordingPolicy.Step(kind = SkillRecordingPolicy.StepKind.TAP, timeoutMs = 99_999),
        )
        assertEquals(1000 + SkillRecordingPolicy.MAX_TIMEOUT_MS, SkillRecordingPolicy.estimateDurationMs(steps))
    }

    @Test
    fun stepKindWireRoundTrip() {
        for (kind in SkillRecordingPolicy.StepKind.entries) {
            assertEquals(kind, SkillRecordingPolicy.StepKind.fromWire(kind.wire))
        }
        assertEquals(
            SkillRecordingPolicy.StepKind.TAP,
            SkillRecordingPolicy.StepKind.fromWire(" TAP "),
        )
        assertNull(SkillRecordingPolicy.StepKind.fromWire("shell"))
        assertNull(SkillRecordingPolicy.StepKind.fromWire(null))
    }
}
