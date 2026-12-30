package com.openminis.app.provider.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-logic checks for the global User-Agent compatibility profile. */
class ClientHeaderCompatTest {

    @Test
    fun modeIdFallsBackToOff() {
        assertEquals(ClientHeaderCompat.Mode.OFF, ClientHeaderCompat.Mode.fromId(null))
        assertEquals(ClientHeaderCompat.Mode.OFF, ClientHeaderCompat.Mode.fromId("bogus"))
        assertEquals(ClientHeaderCompat.Mode.DORO, ClientHeaderCompat.Mode.fromId("doro"))
        assertEquals(ClientHeaderCompat.Mode.CUSTOM, ClientHeaderCompat.Mode.fromId("custom"))
    }

    @Test
    fun validUserAgentsAreAccepted() {
        assertEquals("DoroMinis/1.15 (Android 14)", ClientHeaderCompat.validateUserAgent("  DoroMinis/1.15 (Android 14)  "))
        // printable ASCII up to 256 chars is fine
        assertEquals("a".repeat(256), ClientHeaderCompat.validateUserAgent("a".repeat(256)))
    }

    @Test
    fun headerInjectionAndNonAsciiAreRejected() {
        assertNull(ClientHeaderCompat.validateUserAgent(""))
        assertNull(ClientHeaderCompat.validateUserAgent("   "))
        assertNull(ClientHeaderCompat.validateUserAgent("a".repeat(257)))
        assertNull(ClientHeaderCompat.validateUserAgent("a\r\nX-Evil: 1"))
        assertNull(ClientHeaderCompat.validateUserAgent("a\nb"))
        assertNull(ClientHeaderCompat.validateUserAgent("中文 UA"))
    }
}
