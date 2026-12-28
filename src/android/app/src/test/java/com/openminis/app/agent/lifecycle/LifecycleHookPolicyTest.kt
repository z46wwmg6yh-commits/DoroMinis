package com.openminis.app.agent.lifecycle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka lifecycle hooks] Pure JVM tests — DECLARED ONLY, not
 * run in this round (no Gradle/Kotlin execution was performed).
 *
 * They pin the safety gates of the hook feature: default off, command edits
 * revoke authorization, blank/oversized/multiline commands rejected, output
 * bounded and stripped of control characters.
 */
class LifecycleHookPolicyTest {

    private fun cfg(
        start: String = "echo hi",
        end: String = "",
        enabled: Boolean = true,
        authorized: Boolean = true,
    ) = LifecycleHookPolicy.Config(start, end, enabled, authorized)

    @Test
    fun defaultConfigNeverFires() {
        val c = LifecycleHookPolicy.Config()
        assertFalse(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.START))
        assertFalse(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.END))
    }

    @Test
    fun disabledNeverFires() {
        assertFalse(LifecycleHookPolicy.shouldFire(cfg(enabled = false), LifecycleHookPolicy.Event.START))
    }

    @Test
    fun unauthorizedNeverFires() {
        assertFalse(LifecycleHookPolicy.shouldFire(cfg(authorized = false), LifecycleHookPolicy.Event.START))
    }

    @Test
    fun firesOnlyTheEventWithACommand() {
        val c = cfg(start = "echo hi", end = "")
        assertTrue(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.START))
        assertFalse(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.END))
    }

    @Test
    fun blankOrNonCommandIsNotACommand() {
        assertFalse(LifecycleHookPolicy.shouldFire(cfg(start = "   ", authorized = true), LifecycleHookPolicy.Event.START))
    }

    @Test
    fun multilineCommandRejected() {
        assertNull(LifecycleHookPolicy.validateCommand("echo a\necho b"))
        assertNull(LifecycleHookPolicy.validateCommand("echo a\recho b"))
        assertNull(LifecycleHookPolicy.validateCommand("echo a\u0000b"))
    }

    @Test
    fun commandIsTrimmedAndLengthLimited() {
        assertEquals("echo hi", LifecycleHookPolicy.validateCommand("  echo hi  "))
        assertNull(LifecycleHookPolicy.validateCommand(""))
        assertNull(LifecycleHookPolicy.validateCommand("   "))
        val tooLong = "a".repeat(LifecycleHookPolicy.MAX_COMMAND_LENGTH + 1)
        assertNull(LifecycleHookPolicy.validateCommand(tooLong))
        assertEquals(
            LifecycleHookPolicy.MAX_COMMAND_LENGTH,
            LifecycleHookPolicy.validateCommand("a".repeat(LifecycleHookPolicy.MAX_COMMAND_LENGTH))?.length,
        )
    }

    @Test
    fun commandForEventPicksTheRightField() {
        val c = cfg(start = "echo start", end = "echo end")
        assertEquals("echo start", LifecycleHookPolicy.commandFor(c, LifecycleHookPolicy.Event.START))
        assertEquals("echo end", LifecycleHookPolicy.commandFor(c, LifecycleHookPolicy.Event.END))
    }

    @Test
    fun outputIsBoundedAndControlCharsDropped() {
        val raw = "line1\nline2\u0007\u001b[31mred"
        val out = LifecycleHookPolicy.redactOutput(raw, 400)
        assertFalse(out.contains("\u0007"))
        assertFalse(out.contains("\u001b"))
        assertTrue(out.contains("line1"))
        val long = "x".repeat(1000)
        val cut = LifecycleHookPolicy.redactOutput(long, 50)
        assertEquals(51, cut.length) // 50 chars + ellipsis
        assertTrue(cut.endsWith("…"))
    }

    @Test
    fun responseEventHasItsOwnCommandAndGate() {
        val c = LifecycleHookPolicy.Config(
            startCommand = "", endCommand = "", enabled = true, authorized = true,
            responseCommand = "echo reply",
        )
        assertTrue(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.RESPONSE))
        assertEquals("echo reply", LifecycleHookPolicy.commandFor(c, LifecycleHookPolicy.Event.RESPONSE))
        assertFalse(LifecycleHookPolicy.shouldFire(c, LifecycleHookPolicy.Event.START))
        assertFalse(LifecycleHookPolicy.shouldFire(c.copy(enabled = false), LifecycleHookPolicy.Event.RESPONSE))
        assertFalse(LifecycleHookPolicy.shouldFire(c.copy(authorized = false), LifecycleHookPolicy.Event.RESPONSE))
    }

    @Test
    fun responseCommandDefaultsBlankAndEventListHasThree() {
        assertEquals("", LifecycleHookPolicy.Config().responseCommand)
        assertEquals(3, LifecycleHookPolicy.Event.entries.size)
        assertEquals("response", LifecycleHookPolicy.Event.RESPONSE.wire)
    }
}
