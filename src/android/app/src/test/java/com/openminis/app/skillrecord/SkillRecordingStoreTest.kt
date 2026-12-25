package com.openminis.app.skillrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / skill recording] Pure JVM tests for the recorded-skill model
 * and its JSON library codec. No Android APIs are touched.
 */
class SkillRecordingStoreTest {

    private fun tap(label: String, x: Int = 10, y: Int = 20) = SkillRecordingStore.Step(
        kind = SkillRecordingPolicy.StepKind.TAP, label = label, x = x, y = y,
    )

    private fun skill(
        id: String = "sk_1",
        name: String = "demo",
        pkg: String = "com.example.app",
        steps: List<SkillRecordingStore.Step> = listOf(tap("OK")),
    ) = SkillRecordingStore.Skill(
        id = id, name = name, packageName = pkg, createdAt = 1234L, steps = steps,
    )

    @Test
    fun roundTripKeepsStepsAndMasking() {
        val original = listOf(
            skill(
                steps = listOf(
                    tap("登录"),
                    SkillRecordingStore.Step(
                        kind = SkillRecordingPolicy.StepKind.INPUT,
                        label = "密码", text = "hunter2", masked = true,
                    ),
                    SkillRecordingStore.Step(
                        kind = SkillRecordingPolicy.StepKind.SCROLL, text = "down",
                    ),
                ),
            ),
        )
        val decoded = SkillRecordingStore.decode(SkillRecordingStore.encode(original))
        assertEquals(1, decoded.size)
        val s = decoded[0]
        assertEquals("sk_1", s.id)
        assertEquals("com.example.app", s.packageName)
        assertEquals(3, s.steps.size)
        assertEquals("登录", s.steps[0].label)
        assertTrue(s.steps[1].masked)
        assertEquals("", s.steps[1].text) // masked text is never encoded or decoded back
        assertEquals("down", s.steps[2].text)
    }

    @Test
    fun encodeDropsMaskedTextAndBoundsFields() {
        val long = "x".repeat(SkillRecordingStore.MAX_TEXT_CHARS + 50)
        val s = skill(
            name = "n".repeat(200),
            steps = listOf(
                SkillRecordingStore.Step(
                    kind = SkillRecordingPolicy.StepKind.INPUT,
                    label = "l".repeat(300),
                    text = long,
                ),
                SkillRecordingStore.Step(
                    kind = SkillRecordingPolicy.StepKind.INPUT, text = "secret", masked = true,
                ),
            ),
        )
        val decoded = SkillRecordingStore.decode(SkillRecordingStore.encode(listOf(s)))[0]
        assertEquals(SkillRecordingStore.MAX_NAME_CHARS, decoded.name.length)
        assertEquals(SkillRecordingPolicy.MAX_LABEL_CHARS, decoded.steps[0].label.length)
        assertEquals(SkillRecordingStore.MAX_TEXT_CHARS, decoded.steps[0].text.length)
        assertEquals("", decoded.steps[1].text)
        assertTrue(decoded.steps[1].masked)
    }

    @Test
    fun sanitizeRejectsBadPackageAndEmptySteps() {
        assertNull(SkillRecordingStore.sanitizeSkill(skill(pkg = "not a package")))
        assertNull(SkillRecordingStore.sanitizeSkill(skill(steps = emptyList())))
        assertNull(SkillRecordingStore.sanitizeSkill(null))
    }

    @Test
    fun stepCapIsEnforced() {
        val many = (1..SkillRecordingPolicy.MAX_STEPS + 15).map { tap("b$it") }
        val decoded = SkillRecordingStore.decode(
            SkillRecordingStore.encode(listOf(skill(steps = many))),
        )[0]
        assertEquals(SkillRecordingPolicy.MAX_STEPS, decoded.steps.size)
    }

    @Test
    fun corruptAndUnknownVersionYieldEmptyLibrary() {
        assertTrue(SkillRecordingStore.decode(null).isEmpty())
        assertTrue(SkillRecordingStore.decode("").isEmpty())
        assertTrue(SkillRecordingStore.decode("{not json").isEmpty())
        assertTrue(SkillRecordingStore.decode("{\"v\":99,\"skills\":[]}").isEmpty())
        assertTrue(SkillRecordingStore.decode("{\"v\":1,\"skills\":[{\"id\":\"a\"}]}").isEmpty())
    }

    @Test
    fun duplicateIdsAreDroppedOnDecode() {
        val raw = SkillRecordingStore.encode(listOf(skill(id = "dup"), skill(id = "dup")))
        assertEquals(1, SkillRecordingStore.decode(raw).size)
    }

    @Test
    fun unknownStepKindIsSkippedButSkillSurvives() {
        val raw = "{\"v\":1,\"skills\":[{\"id\":\"a\",\"name\":\"n\",\"pkg\":\"com.example.app\"," +
            "\"created\":1,\"steps\":[{\"k\":\"shell\",\"text\":\"rm -rf\"},{\"k\":\"tap\",\"label\":\"OK\"}]}]}"
        val decoded = SkillRecordingStore.decode(raw)
        assertEquals(1, decoded.size)
        assertEquals(1, decoded[0].steps.size)
        assertEquals(SkillRecordingPolicy.StepKind.TAP, decoded[0].steps[0].kind)
    }

    @Test
    fun stepSummaryDescribesEachKind() {
        assertTrue(SkillRecordingStore.stepSummary(tap("OK")).contains("OK"))
        assertTrue(
            SkillRecordingStore.stepSummary(
                SkillRecordingStore.Step(
                    kind = SkillRecordingPolicy.StepKind.INPUT, label = "pwd", masked = true,
                ),
            ).contains("••••"),
        )
        assertFalse(
            SkillRecordingStore.stepSummary(
                SkillRecordingStore.Step(
                    kind = SkillRecordingPolicy.StepKind.INPUT, label = "pwd", text = "x", masked = true,
                ),
            ).contains("x ="),
        )
    }

    @Test
    fun defaultNameHasPackageTailAndTime() {
        val name = SkillRecorder.defaultName("com.example.app", 0L)
        assertTrue(name.startsWith("app · "))
        assertTrue(name.contains(":"))
    }
}
