package com.openminis.app.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / Feed] Pure JVM tests for the activity-feed ring buffer. */
class FeedPolicyTest {

    @Test
    fun addAppendsAndKeepsNewestBounded() {
        var list = emptyList<FeedPolicy.Event>()
        for (i in 1..FeedPolicy.MAX_EVENTS + 5) {
            list = FeedPolicy.add(list, "evolve", "note $i", at = i.toLong())
        }
        assertEquals(FeedPolicy.MAX_EVENTS, list.size)
        assertEquals("note 6", list.first().text)
        assertEquals("note ${FeedPolicy.MAX_EVENTS + 5}", list.last().text)
    }

    @Test
    fun kindAndTextAreCleanedAndCapped() {
        val e = FeedPolicy.add(emptyList(), "  EVOLVE ", " line1\nline2 " + "x".repeat(300), at = 9L)
        assertEquals(1, e.size)
        assertEquals("evolve", e[0].kind)
        assertEquals(FeedPolicy.MAX_TEXT, e[0].text.length)
        assertTrue(e[0].text.contains("line1 line2"))
    }

    @Test
    fun blankKindOrTextIsIgnored() {
        assertTrue(FeedPolicy.add(emptyList(), "", "text").isEmpty())
        assertTrue(FeedPolicy.add(emptyList(), "evolve", "   ").isEmpty())
    }

    @Test
    fun codecRoundTripAndGarbageFailsClosed() {
        val list = listOf(FeedPolicy.Event(1L, "evolve", "a"), FeedPolicy.Event(2L, "checkpoint", "/x"))
        assertEquals(list, FeedPolicy.decode(FeedPolicy.encode(list)))
        assertTrue(FeedPolicy.decode(null).isEmpty())
        assertTrue(FeedPolicy.decode("{nope").isEmpty())
        assertTrue(FeedPolicy.decode("{\"v\":7,\"events\":[]}").isEmpty())
    }
}
