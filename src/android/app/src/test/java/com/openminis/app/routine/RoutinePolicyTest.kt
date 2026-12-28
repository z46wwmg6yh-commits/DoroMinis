package com.openminis.app.routine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / Routines] Pure JVM tests for the routine list policy. */
class RoutinePolicyTest {

    @Test
    fun addCleansNameAndCapsPrompt() {
        val list = RoutinePolicy.add(emptyList(), "  每日汇报\n第二行  ", "do it")!!
        assertEquals("每日汇报 第二行", list[0].name)
        val long = RoutinePolicy.add(emptyList(), "", "p".repeat(RoutinePolicy.MAX_PROMPT + 50))!!
        assertEquals(RoutinePolicy.MAX_PROMPT, long[0].prompt.length)
        assertNull(RoutinePolicy.add(emptyList(), "x", "   "))
    }

    @Test
    fun listIsCappedDroppingOldest() {
        var l: List<RoutinePolicy.Routine> = emptyList()
        for (i in 1..RoutinePolicy.MAX_ROUTINES + 3) {
            l = RoutinePolicy.add(l, "r$i", "prompt $i", now = i.toLong())!!
        }
        assertEquals(RoutinePolicy.MAX_ROUTINES, l.size)
        assertEquals("prompt 4", l.first().prompt)
        assertEquals("prompt ${RoutinePolicy.MAX_ROUTINES + 3}", l.last().prompt)
    }

    @Test
    fun removeAndCodecRoundTrip() {
        val l = RoutinePolicy.add(emptyList(), "a", "do a", now = 1)!!
        val l2 = RoutinePolicy.add(l, "b", "do b", now = 2)!!
        assertEquals(2, RoutinePolicy.decode(RoutinePolicy.encode(l2)).size)
        assertEquals(1, RoutinePolicy.remove(l2, l2[0].id).size)
    }

    @Test
    fun decodeFailsClosed() {
        assertTrue(RoutinePolicy.decode(null).isEmpty())
        assertTrue(RoutinePolicy.decode("{bad").isEmpty())
        assertTrue(RoutinePolicy.decode("{\"v\":9,\"routines\":[]}").isEmpty())
    }
}
