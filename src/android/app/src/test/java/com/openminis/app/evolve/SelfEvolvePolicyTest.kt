package com.openminis.app.evolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / self-evolution] Pure JVM tests for the learned-lesson policy. */
class SelfEvolvePolicyTest {

    private fun note(text: String, at: Long = 1L, id: String = "ev_$at") =
        SelfEvolvePolicy.Note(id = id, text = text, createdAt = at)

    @Test
    fun addTrimsToOneLineAndCapsLength() {
        val long = "a".repeat(SelfEvolvePolicy.MAX_CHARS + 50)
        val m = SelfEvolvePolicy.add(emptyList(), "  first\nsecond  ")
        assertEquals("first second", m!![0].text)
        val capped = SelfEvolvePolicy.add(emptyList(), long)!!
        assertEquals(SelfEvolvePolicy.MAX_CHARS, capped[0].text.length)
        assertNull(SelfEvolvePolicy.add(emptyList(), "   "))
    }

    @Test
    fun duplicateTextIsRefreshedNotDuplicated() {
        var m = SelfEvolvePolicy.add(emptyList(), "记住用户喜欢简短回答")!!
        m = SelfEvolvePolicy.add(m, "记住用户喜欢简短回答")!!
        assertEquals(1, m.size)
    }

    @Test
    fun oldestDroppedPastCap() {
        var m: List<SelfEvolvePolicy.Note> = emptyList()
        for (i in 1..SelfEvolvePolicy.MAX_NOTES + 5) {
            m = SelfEvolvePolicy.add(m, "lesson $i", now = i.toLong())!!
        }
        assertEquals(SelfEvolvePolicy.MAX_NOTES, m.size)
        assertEquals("lesson 6", m.first().text)
        assertEquals("lesson ${SelfEvolvePolicy.MAX_NOTES + 5}", m.last().text)
    }

    @Test
    fun removeAndEncodeDecodeRoundTrip() {
        val m = listOf(note("a", 1, "id1"), note("b", 2, "id2"))
        val raw = SelfEvolvePolicy.encode(m)
        val back = SelfEvolvePolicy.decode(raw)
        assertEquals(listOf("a", "b"), back.map { it.text })
        assertEquals(listOf("b"), SelfEvolvePolicy.remove(back, "id1").map { it.text })
    }

    @Test
    fun decodeFailsClosedOnGarbage() {
        assertTrue(SelfEvolvePolicy.decode(null).isEmpty())
        assertTrue(SelfEvolvePolicy.decode("{oops").isEmpty())
        assertTrue(SelfEvolvePolicy.decode("{\"v\":9,\"notes\":[]}").isEmpty())
    }

    @Test
    fun fragmentIsNullWhenEmptyAndListsNotesOtherwise() {
        assertNull(SelfEvolvePolicy.fragment(emptyList()))
        val f = SelfEvolvePolicy.fragment(listOf(note("先给结论再解释"), note("别用「好的」开头")))
        assertNotNull(f)
        assertTrue(f!!.startsWith("# 自进化笔记"))
        assertTrue(f.contains("- 先给结论再解释"))
        assertTrue(f.contains("- 别用「好的」开头"))
    }
}
