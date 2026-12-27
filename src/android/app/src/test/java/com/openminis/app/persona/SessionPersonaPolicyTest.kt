package com.openminis.app.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / session persona override] Pure JVM tests for the policy and
 * the JSON codec. No Android APIs.
 */
class SessionPersonaPolicyTest {

    @Test
    fun setAndGetRoundTrip() {
        val m = SessionPersonaPolicy.set(emptyMap(), "sess-1", "  用海盗口吻说话  ")
        assertEquals("用海盗口吻说话", SessionPersonaPolicy.get(m, "sess-1"))
        assertNull(SessionPersonaPolicy.get(m, "sess-2"))
        assertNull(SessionPersonaPolicy.get(m, null))
    }

    @Test
    fun blankTextRemovesTheOverride() {
        val m = SessionPersonaPolicy.set(emptyMap(), "s1", "persona")
        val cleared = SessionPersonaPolicy.set(m, "s1", "   ")
        assertTrue(cleared.isEmpty())
    }

    @Test
    fun textIsTrimmedAndCapped() {
        val long = "a".repeat(SessionPersonaPolicy.MAX_CHARS + 100)
        val m = SessionPersonaPolicy.set(emptyMap(), "s1", long)
        assertEquals(SessionPersonaPolicy.MAX_CHARS, m["s1"]!!.length)
    }

    @Test
    fun sessionCountIsCapped() {
        var m = emptyMap<String, String>()
        for (i in 1..SessionPersonaPolicy.MAX_SESSIONS + 10) {
            m = SessionPersonaPolicy.set(m, "s$i", "p$i")
        }
        assertEquals(SessionPersonaPolicy.MAX_SESSIONS, m.size)
    }

    @Test
    fun blankSessionIdIsIgnored() {
        val m = SessionPersonaPolicy.set(emptyMap(), "   ", "text")
        assertTrue(m.isEmpty())
    }

    @Test
    fun codecRoundTripAndGarbageFailsClosed() {
        val m = SessionPersonaPolicy.set(emptyMap(), "s1", "gentle tone")
        val raw = SessionPersonaPolicy.encode(m)
        assertEquals(m, SessionPersonaPolicy.decode(raw))
        assertTrue(SessionPersonaPolicy.decode(null).isEmpty())
        assertTrue(SessionPersonaPolicy.decode("{oops").isEmpty())
        assertTrue(SessionPersonaPolicy.decode("{\"v\":9,\"overrides\":{\"s1\":\"x\"}}").isEmpty())
        assertTrue(SessionPersonaPolicy.decode("{\"v\":1}").isEmpty())
    }

    @Test
    fun decodeDropsBlankValuesAndCapsCount() {
        val items = (1..SessionPersonaPolicy.MAX_SESSIONS + 5).joinToString(",") { "\"s$it\":\"p$it\"" }
        val raw = "{\"v\":1,\"overrides\":{$items,\"blank\":\"   \"}}"
        val m = SessionPersonaPolicy.decode(raw)
        assertEquals(SessionPersonaPolicy.MAX_SESSIONS, m.size)
        assertTrue(!m.containsKey("blank"))
    }

    @Test
    fun fragmentIsNullForBlankAndMentionsSessionScope() {
        assertNull(SessionPersonaPolicy.fragment(null))
        assertNull(SessionPersonaPolicy.fragment("   "))
        val f = SessionPersonaPolicy.fragment("用海盗口吻说话")
        assertNotNull(f)
        assertTrue(f!!.contains("本次会话"))
        assertTrue(f.contains("用海盗口吻说话"))
    }
}
