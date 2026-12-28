package com.openminis.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for the model-slot policy: no Android, no prefs, no models.
 */
class ModelSlotPolicyTest {

    @Test
    fun emptySlotsMeanNoOverride() {
        assertNull(ModelSlotPolicy.slotFor(emptyList(), 0))
        assertNull(ModelSlotPolicy.slotFor(emptyList(), 5))
    }

    @Test
    fun slotChoiceRotatesOverRunningChildCount() {
        val slots = listOf("g1", "g2", "g3")
        assertEquals("g1", ModelSlotPolicy.slotFor(slots, 0))
        assertEquals("g2", ModelSlotPolicy.slotFor(slots, 1))
        assertEquals("g3", ModelSlotPolicy.slotFor(slots, 2))
        assertEquals("g1", ModelSlotPolicy.slotFor(slots, 3))
        assertEquals("g2", ModelSlotPolicy.slotFor(slots, 4))
        // A single slot is always that slot.
        assertEquals("g1", ModelSlotPolicy.slotFor(listOf("g1"), 7))
    }

    @Test
    fun encodeDecodeRoundTripsInOrder() {
        val slots = listOf("a", "b", "c")
        assertEquals(slots, ModelSlotPolicy.decode(ModelSlotPolicy.encode(slots)))
    }

    @Test
    fun decodeIsFailClosedAndSanitises() {
        assertTrue(ModelSlotPolicy.decode(null).isEmpty())
        assertTrue(ModelSlotPolicy.decode("").isEmpty())
        assertTrue(ModelSlotPolicy.decode("not json").isEmpty())
        assertTrue(ModelSlotPolicy.decode("""{"v":99,"slots":["a"]}""").isEmpty())
        // Duplicates collapse once, blanks and over-long ids are dropped.
        val messy = """{"v":1,"slots":["a","a","  b  ","","${"x".repeat(200)}","c"]}"""
        assertEquals(listOf("a", "b", "c"), ModelSlotPolicy.decode(messy))
        // Never more than the slot cap.
        val many = (0 until ModelSlotPolicy.MAX_SLOTS + 5).joinToString(",") { "\"g$it\"" }
        assertEquals(ModelSlotPolicy.MAX_SLOTS, ModelSlotPolicy.decode("""{"v":1,"slots":[$many]}""").size)
    }

    @Test
    fun removeAtDropsOnlyThatPositionAndIgnoresOutOfRange() {
        val slots = listOf("a", "b", "c")
        assertEquals(listOf("a", "c"), ModelSlotPolicy.removeAt(slots, 1))
        assertEquals(listOf("b", "c"), ModelSlotPolicy.removeAt(slots, 0))
        assertEquals(slots, ModelSlotPolicy.removeAt(slots, 9))
        assertEquals(slots, ModelSlotPolicy.removeAt(slots, -1))
    }

    @Test
    fun retainKnownDropsDeletedGroups() {
        assertEquals(
            listOf("keep1", "keep2"),
            ModelSlotPolicy.retainKnown(listOf("keep1", "gone", "keep2"), setOf("keep1", "keep2")),
        )
        assertTrue(ModelSlotPolicy.retainKnown(listOf("x"), emptySet()).isEmpty())
    }
}
