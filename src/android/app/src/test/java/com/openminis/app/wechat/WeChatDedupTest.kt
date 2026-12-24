package com.openminis.app.wechat

import io.github.nanomuse.wechat.WeChatDedup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [WeChat v2] Pure replay-guard tests — declared only, not run this round. */
class WeChatDedupTest {

    @Test
    fun firstSightingIsNewSecondIsDuplicate() {
        val (next, new1) = WeChatDedup.record(emptyList(), "msg-1")
        assertTrue(new1)
        assertEquals(listOf("msg-1"), next)
        val (again, new2) = WeChatDedup.record(next, "msg-1")
        assertFalse(new2)
        assertEquals(next, again)
    }

    @Test
    fun newestFirstAndBoundedToMax() {
        var seen = emptyList<String>()
        for (i in 1..5) {
            val (n, ok) = WeChatDedup.record(seen, "m$i", max = 3)
            assertTrue(ok)
            seen = n
        }
        assertEquals(listOf("m5", "m4", "m3"), seen)
    }

    @Test
    fun emptyIdIsTreatedAsNewWithoutMutating() {
        val (next, ok) = WeChatDedup.record(listOf("m1"), "  ")
        assertTrue(ok)
        assertEquals(listOf("m1"), next)
    }

    @Test
    fun trimsWhitespaceWhenComparing() {
        val (next, ok) = WeChatDedup.record(emptyList(), "  id-9 ")
        assertTrue(ok)
        assertEquals(listOf("id-9"), next)
        val (_, dup) = WeChatDedup.record(next, "id-9")
        assertFalse(dup)
    }
}
