package com.openminis.app.lore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / world book] Pure JVM tests for the lorebook policy: parsing,
 * sanitising, keyword matching, budgets and the codec. No Android APIs.
 */
class LorebookPolicyTest {

    private fun entry(
        id: String = "a",
        name: String = "设定A",
        keys: List<String> = listOf("苹果"),
        content: String = "苹果是一种水果。",
        enabled: Boolean = true,
        constant: Boolean = false,
        caseSensitive: Boolean = false,
    ) = LorebookPolicy.Entry(id, name, keys, content, enabled, constant, caseSensitive)

    @Test
    fun parseKeysSplitsOnCommaVariantsAndDedupes() {
        val keys = LorebookPolicy.parseKeys("苹果, 香蕉，苹果；梨\n西瓜;")
        assertEquals(listOf("苹果", "香蕉", "梨", "西瓜"), keys)
        assertTrue(LorebookPolicy.parseKeys("  ,,  ").isEmpty())
    }

    @Test
    fun sanitizeRequiresContentAndKeysOrConstant() {
        assertNull(LorebookPolicy.sanitizeEntry(entry(keys = emptyList())))
        assertNull(LorebookPolicy.sanitizeEntry(entry(content = "   ")))
        assertNotNull(LorebookPolicy.sanitizeEntry(entry(keys = emptyList(), constant = true)))
    }

    @Test
    fun sanitizeCapsFields() {
        val e = LorebookPolicy.sanitizeEntry(
            entry(
                name = "n".repeat(200),
                keys = (1..40).map { "k$it" },
                content = "c".repeat(5000),
            ),
        )!!
        assertEquals(LorebookPolicy.MAX_NAME_CHARS, e.name.length)
        assertEquals(LorebookPolicy.MAX_KEYS, e.keys.size)
        assertEquals(LorebookPolicy.MAX_CONTENT_CHARS, e.content.length)
    }

    @Test
    fun sanitizeDropsDuplicateIdsAndCapsEntries() {
        val many = (1..LorebookPolicy.MAX_ENTRIES + 10).map { entry(id = "e$it") }
        assertEquals(LorebookPolicy.MAX_ENTRIES, LorebookPolicy.sanitize(many).size)
        assertEquals(1, LorebookPolicy.sanitize(listOf(entry(id = "x"), entry(id = "x"))).size)
    }

    @Test
    fun keywordMatchIsCaseInsensitiveByDefault() {
        val e = entry(keys = listOf("iPhone"))
        val hits = LorebookPolicy.select(listOf(e), "我买了 iphone 15")
        assertEquals(1, hits.size)
        assertEquals("iPhone", hits[0].matchedKey)
    }

    @Test
    fun caseSensitiveEntryDoesNotMatchWrongCase() {
        val e = entry(keys = listOf("iPhone"), caseSensitive = true)
        assertTrue(LorebookPolicy.select(listOf(e), "我买了 iphone 15").isEmpty())
        assertEquals(1, LorebookPolicy.select(listOf(e), "我买了 iPhone 15").size)
    }

    @Test
    fun constantEntryAlwaysHitsEvenWithoutKeywords() {
        val e = entry(keys = emptyList(), constant = true, content = "世界背景：2026 年。")
        val hits = LorebookPolicy.select(listOf(e), "随便说点什么")
        assertEquals(1, hits.size)
        assertNull(hits[0].matchedKey)
    }

    @Test
    fun disabledAndNonMatchingEntriesAreSkipped() {
        val entries = listOf(
            entry(id = "a", keys = listOf("苹果")),
            entry(id = "b", keys = listOf("香蕉"), enabled = false),
            entry(id = "c", keys = listOf("橘子")),
        )
        val hits = LorebookPolicy.select(entries, "我想吃香蕉和苹果")
        assertEquals(1, hits.size)
        assertEquals("a", hits[0].entry.id)
    }

    @Test
    fun hitCountAndBudgetAreCapped() {
        val many = (1..20).map { entry(id = "e$it", keys = listOf("触发"), content = "x".repeat(500)) }
        val capped = LorebookPolicy.select(many, "触发")
        assertEquals(LorebookPolicy.MAX_HITS, capped.size)

        val big = (1..5).map { entry(id = "b$it", keys = listOf("触发"), content = "y".repeat(1000)) }
        val budgeted = LorebookPolicy.select(big, "触发", budgetChars = 2500)
        assertEquals(2, budgeted.size)
    }

    @Test
    fun emptyTextMatchesNothingEvenForConstantEntries() {
        val e = entry(keys = emptyList(), constant = true)
        assertTrue(LorebookPolicy.select(listOf(e), "").isEmpty())
        assertTrue(LorebookPolicy.select(listOf(e), null).isEmpty())
    }

    @Test
    fun fragmentContainsNameAndContentAndIsNullWhenEmpty() {
        assertNull(LorebookPolicy.promptFragment(emptyList()))
        val frag = LorebookPolicy.fragmentFor(listOf(entry()), "苹果")!!
        assertTrue(frag.startsWith("# 世界书"))
        assertTrue(frag.contains("设定A"))
        assertTrue(frag.contains("苹果是一种水果。"))
    }

    @Test
    fun codecRoundTripAndRejectsGarbage() {
        val raw = LorebookPolicy.encode(listOf(entry(id = "a"), entry(id = "b", constant = true, keys = emptyList())))
        val back = LorebookPolicy.decode(raw)
        assertEquals(2, back.size)
        assertEquals("a", back[0].id)
        assertTrue(back[1].constant)
        assertTrue(LorebookPolicy.decode(null).isEmpty())
        assertTrue(LorebookPolicy.decode("{nope").isEmpty())
        assertTrue(LorebookPolicy.decode("{\"v\":9,\"entries\":[]}").isEmpty())
    }

    @Test
    fun scanIsLimitedToMaxScanChars() {
        val e = entry(keys = listOf("尾巴"))
        val text = "x".repeat(LorebookPolicy.MAX_SCAN_CHARS + 10) + "尾巴"
        assertTrue(LorebookPolicy.select(listOf(e), text).isEmpty())
        assertFalse(LorebookPolicy.select(listOf(e), "尾巴在这里").isEmpty())
    }
}
