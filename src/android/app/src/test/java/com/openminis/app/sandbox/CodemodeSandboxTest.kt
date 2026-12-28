package com.openminis.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the codemode sandbox. The host is a plain fake, so nothing here
 * touches a tool, a permission gate or the network — only the script engine,
 * the bridge shape and the budgets.
 */
class CodemodeSandboxTest {

    private class FakeHost(
        private val names: Set<String> = setOf("echo", "add"),
        private val answer: (String, String) -> String = { name, args -> "$name($args)" },
    ) : CodemodeSandbox.ToolHost {
        val calls = mutableListOf<Pair<String, String>>()
        override fun callableToolNames(): Set<String> = names
        override fun callTool(name: String, argsJson: String): String {
            calls += name to argsJson
            return answer(name, argsJson)
        }
    }

    @Test
    fun scriptReturnsFinalValueAndToolResultsStayInside() {
        val host = FakeHost()
        val run = CodemodeSandbox(host).run(
            "var a = tools.echo({\"x\":1}); var b = tools.add({\"n\":2}); return a + '|' + b;",
        )
        assertNull(run.error)
        assertFalse(run.timedOut)
        assertFalse(run.limitExceeded)
        assertEquals("echo({\"x\":1})|add({\"n\":2})", run.valueJson)
        assertEquals(2, run.toolCalls)
        assertEquals(2, host.calls.size)
    }

    @Test
    fun nonStringReturnValuesAreJsonSerialized() {
        val run = CodemodeSandbox(FakeHost()).run("return {a: 1, b: [2, 3]};")
        assertNull(run.error)
        assertEquals("{\"a\":1,\"b\":[2,3]}", run.valueJson)
    }

    @Test
    fun noReturnValueIsReportedNotAnError() {
        val run = CodemodeSandbox(FakeHost()).run("var x = 1;")
        assertNull(run.error)
        assertNull(run.valueJson)
    }

    @Test
    fun javaClassesAreInvisibleToScripts() {
        val run = CodemodeSandbox(FakeHost()).run("return java.lang.System.getProperty('user.home');")
        assertNotNull(run.error)
        assertNull(run.valueJson)
    }

    @Test
    fun toolCallCapIsABudgetTripNotATimeout() {
        val host = FakeHost()
        val sandbox = CodemodeSandbox(host, CodemodeSandbox.Limits(maxToolCalls = 3))
        val run = sandbox.run("var i = 0; while (i < 10) { tools.echo({}); i++; } return i;")
        assertTrue(run.limitExceeded)
        assertFalse(run.timedOut)
        assertNotNull(run.error)
        assertEquals(3, host.calls.size)
    }

    @Test
    fun instructionBudgetStopsAComputeOnlyLoop() {
        val sandbox = CodemodeSandbox(
            FakeHost(),
            CodemodeSandbox.Limits(maxInstructions = 200_000L, instructionObserverThreshold = 1_000),
        )
        val run = sandbox.run("while (true) { }")
        assertTrue(run.timedOut)
        assertFalse(run.limitExceeded)
        assertNotNull(run.error)
    }

    @Test
    fun scriptErrorsCarryTheRhinoPosition() {
        val run = CodemodeSandbox(FakeHost()).run("this is not javascript(")
        assertNotNull(run.error)
        assertTrue(run.error!!.contains("codemode failed"))
        assertNull(run.valueJson)
    }

    @Test
    fun nullAndUndefinedArgumentsBecomeAnEmptyObject() {
        val host = FakeHost()
        val run = CodemodeSandbox(host).run("tools.echo(); tools.echo(null); return 1;")
        assertNull(run.error)
        assertEquals(listOf("echo" to "{}", "echo" to "{}"), host.calls)
    }

    @Test
    fun stringArgumentsPassThroughVerbatim() {
        val host = FakeHost()
        CodemodeSandbox(host).run("tools.echo('{\"raw\":true}'); return 1;")
        assertEquals("{\"raw\":true}", host.calls.single().second)
    }

    @Test
    fun returnValueIsCappedWithoutCuttingASurrogatePair() {
        val sandbox = CodemodeSandbox(FakeHost(), CodemodeSandbox.Limits(maxReturnJsonChars = 3))
        val run = sandbox.run("return '\uD83D\uDE00\uD83D\uDE00';")
        assertNull(run.error)
        // Each emoji is two UTF-16 units, so a cap of 3 lands inside the
        // second one: the orphaned half is dropped and one emoji survives.
        assertEquals("\uD83D\uDE00", run.valueJson)
        assertTrue(CodemodeSandbox.sliceHead("abc", 0).isEmpty())
        assertEquals("abc", CodemodeSandbox.sliceHead("abc", 9))
    }
}
