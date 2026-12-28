package com.openminis.app.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginCustomPolicyTest {

    @Test
    fun cleanDraftTrimsAndDefaults() {
        val c = PluginCustomPolicy.cleanDraft(PluginCustomPolicy.Draft("  my-plugin  ", "", "", "  does things "))
        assertEquals("my-plugin", c?.name)
        assertEquals("自定义", c?.category)
        assertEquals("MCP", c?.transport)
        assertEquals("does things", c?.summary)
    }

    @Test
    fun cleanDraftRejectsEmptyOrTooLongName() {
        assertNull(PluginCustomPolicy.cleanDraft(PluginCustomPolicy.Draft("   ")))
        assertNull(PluginCustomPolicy.cleanDraft(PluginCustomPolicy.Draft("x".repeat(61))))
        assertNull(PluginCustomPolicy.cleanDraft(PluginCustomPolicy.Draft("ok", summary = "s".repeat(301))))
    }

    @Test
    fun addPutsNewEntryFirstAndReplacesByName() {
        val first = PluginCustomPolicy.add(emptyList(), PluginCustomPolicy.Draft("a"), "id1", 1L)!!
        assertEquals("id1", first[0].id)
        val second = PluginCustomPolicy.add(first, PluginCustomPolicy.Draft("b"), "id2", 2L)!!
        assertEquals(listOf("b", "a"), second.map { it.name })
        val replaced = PluginCustomPolicy.add(second, PluginCustomPolicy.Draft("a", summary = "new"), "id3", 3L)!!
        assertEquals(2, replaced.size)
        assertEquals("new", replaced.first { it.name == "a" }.summary)
    }

    @Test
    fun addStopsAtLimit() {
        var list = emptyList<PluginCustomPolicy.Entry>()
        for (i in 0 until PluginCustomPolicy.MAX_ENTRIES) {
            list = PluginCustomPolicy.add(list, PluginCustomPolicy.Draft("n$i"), "id$i", i.toLong())!!
        }
        assertNull(PluginCustomPolicy.add(list, PluginCustomPolicy.Draft("overflow"), "x", 99L))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val list = PluginCustomPolicy.add(
            emptyList(),
            PluginCustomPolicy.Draft("mine", "网络", "HTTP", "summary", true),
            "id1", 1L,
        )!!
        val back = PluginCustomPolicy.decode(PluginCustomPolicy.encode(list))
        assertEquals(list, back)
    }

    @Test
    fun decodeFailClosedOnBadInput() {
        assertTrue(PluginCustomPolicy.decode(null).isEmpty())
        assertTrue(PluginCustomPolicy.decode("not json").isEmpty())
        assertTrue(PluginCustomPolicy.decode("{\"v\":9,\"entries\":[]}").isEmpty())
    }

    @Test
    fun removeMatchesById() {
        val list = PluginCustomPolicy.add(emptyList(), PluginCustomPolicy.Draft("a"), "id1", 1L)!!
        assertTrue(PluginCustomPolicy.remove(list, "id1").isEmpty())
        assertEquals(1, PluginCustomPolicy.remove(list, "nope").size)
    }

    @Test
    fun toCatalogEntriesMapsFields() {
        val e = PluginCustomPolicy.Entry("id", "n", "c", "t", "s", false)
        val c = PluginCustomPolicy.toCatalogEntries(listOf(e)).single()
        assertEquals("n", c.name)
        assertEquals("t", c.transport)
        assertEquals("c", c.category)
    }
}
