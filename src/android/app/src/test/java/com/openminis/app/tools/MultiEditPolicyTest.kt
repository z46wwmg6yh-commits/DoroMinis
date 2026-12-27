package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / codemode family] Pure JVM tests for multi_edit's edit batch. */
class MultiEditPolicyTest {

    private fun edit(old: String, new: String, all: Boolean = false) =
        MultiEditPolicy.Edit(oldString = old, newString = new, replaceAll = all)

    @Test
    fun appliesSeveralEditsInOrder() {
        val src = "alpha\nbeta\ngamma\n"
        val res = MultiEditPolicy.apply(
            src,
            listOf(edit("alpha", "ALPHA"), edit("gamma", "GAMMA")),
        )
        assertTrue(res is MultiEditPolicy.Result.Ok)
        res as MultiEditPolicy.Result.Ok
        assertEquals("ALPHA\nbeta\nGAMMA\n", res.text)
        assertEquals(2, res.replacements)
    }

    @Test
    fun laterEditSeesEarlierEditsResult() {
        val res = MultiEditPolicy.apply("x = 1\n", listOf(edit("x = 1", "x = 2"), edit("x = 2", "x = 3")))
        res as MultiEditPolicy.Result.Ok
        assertEquals("x = 3\n", res.text)
    }

    @Test
    fun missingOldStringFailsAtomicallyAndNamesTheIndex() {
        val res = MultiEditPolicy.apply("abc\n", listOf(edit("abc", "ABC"), edit("zzz", "!")))
        assertTrue(res is MultiEditPolicy.Result.Fail)
        res as MultiEditPolicy.Result.Fail
        assertEquals(1, res.index)
        assertTrue(res.message.contains("not found"))
    }

    @Test
    fun ambiguousMatchNeedsReplaceAll() {
        val src = "dup\ndup\n"
        val fail = MultiEditPolicy.apply(src, listOf(edit("dup", "one")))
        fail as MultiEditPolicy.Result.Fail
        assertEquals(0, fail.index)
        assertTrue(fail.message.contains("2 times"))

        val ok = MultiEditPolicy.apply(src, listOf(edit("dup", "one", all = true)))
        ok as MultiEditPolicy.Result.Ok
        assertEquals("one\none\n", ok.text)
        assertEquals(2, ok.replacements)
    }

    @Test
    fun emptyOldStringOrNoOpEditIsRejected() {
        val a = MultiEditPolicy.apply("abc", listOf(edit("", "x")))
        assertTrue(a is MultiEditPolicy.Result.Fail)
        val b = MultiEditPolicy.apply("abc", listOf(edit("abc", "abc")))
        assertTrue(b is MultiEditPolicy.Result.Fail)
        (b as MultiEditPolicy.Result.Fail).let { assertEquals(0, it.index) }
    }

    @Test
    fun emptyAndOversizedBatchesAreRejected() {
        val empty = MultiEditPolicy.apply("abc", emptyList())
        assertTrue(empty is MultiEditPolicy.Result.Fail)
        val many = (1..MultiEditPolicy.MAX_EDITS + 1).map { edit("a$it", "b$it") }
        val tooMany = MultiEditPolicy.apply("abc", many)
        assertTrue(tooMany is MultiEditPolicy.Result.Fail)
    }

    @Test
    fun deletionViaEmptyNewStringWorks() {
        val res = MultiEditPolicy.apply("keep\ndrop\n", listOf(edit("drop\n", "")))
        res as MultiEditPolicy.Result.Ok
        assertEquals("keep\n", res.text)
        assertEquals(1, res.replacements)
    }

    @Test
    fun countOccurrencesIsNonOverlapping() {
        assertEquals(2, MultiEditPolicy.countOccurrences("aaaa", "aa"))
        assertEquals(0, MultiEditPolicy.countOccurrences("abc", ""))
    }
}
