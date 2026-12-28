package com.openminis.app.tools

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * End-to-end shape of the codemode entry tool: the switch gate, the injected
 * executor, and the self-recursion refusal. The executor is a fake, so no
 * real tool, permission gate or network is involved.
 */
@RunWith(RobolectricTestRunner::class)
class CodemodeToolExecuteTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun run(args: String, names: Set<String> = setOf("file_read"), invoke: suspend (String, String) -> ToolExecutionResult) =
        runBlocking { CodemodeTool.execute(args, ctx, names, invoke) }

    @Test
    fun toolIsOffByDefaultAndRefusesBeforeRunningAnything() {
        var called = false
        val result = run("""{"tool_title":"t","code":"return 1;"}""") { _, _ -> called = true; ToolExecutionResult("x", true) }
        assertFalse(result.success)
        assertFalse("the script must not run while the switch is off", called)
        assertTrue(result.output.contains("disabled"))
        assertFalse(AgentToolSwitch.CODEMODE.defaultValue)
    }

    @Test
    fun enabledScriptCallsTheInjectedExecutorAndReturnsOnlyItsValue() {
        AgentToolSwitch.CODEMODE.setEnabled(ctx, true)
        val seen = mutableListOf<Pair<String, String>>()
        val result = run(
            """{"tool_title":"t","code":"var a = tools.file_read({\"path\":\"/x\"}); return 'len=' + a.length;"}""",
        ) { name, args -> seen += name to args; ToolExecutionResult("hello", true) }
        assertTrue(result.success)
        assertEquals("len=5", result.output)
        assertEquals(listOf("file_read" to """{"path":"/x"}"""), seen)
        assertEquals("t", result.toolTitle)
    }

    @Test
    fun failedNestedCallReadsAsErrorInTheScript() {
        AgentToolSwitch.CODEMODE.setEnabled(ctx, true)
        val result = run(
            """{"tool_title":"t","code":"return tools.file_read({});"}""",
        ) { _, _ -> ToolExecutionResult("no such file", false) }
        assertTrue(result.success)
        assertEquals("ERROR: no such file", result.output)
    }

    @Test
    fun scriptCannotCallCodemodeAgain() {
        AgentToolSwitch.CODEMODE.setEnabled(ctx, true)
        var nested = false
        val result = run(
            """{"tool_title":"t","code":"return tools.execute_code_js({\"code\":\"return 2;\"});"}""",
            names = setOf("file_read", CodemodeTool.NAME),
        ) { _, _ -> nested = true; ToolExecutionResult("x", true) }
        // First line of defence: execute() drops the entry tool from the
        // callable set, so the script sees no such function at all and fails
        // with a script error. (The bridge's own refusal is covered by
        // CodemodeToolNestingTest.)
        assertFalse(nested)
        assertFalse(result.success)
        assertTrue(result.output.contains("execute_code_js"))
    }

    @Test
    fun missingCodeIsRejectedWithAHonestMessage() {
        AgentToolSwitch.CODEMODE.setEnabled(ctx, true)
        val result = run("""{"tool_title":"t"}""") { _, _ -> ToolExecutionResult("x", true) }
        assertFalse(result.success)
        assertEquals("code required", result.output)
    }

    @Test
    fun scriptErrorFailsTheCallAndKeepsTheModelFacingText() {
        AgentToolSwitch.CODEMODE.setEnabled(ctx, true)
        val result = run("""{"tool_title":"t","code":"while (true) {}","timeout_seconds":1}""") { _, _ -> ToolExecutionResult("x", true) }
        assertFalse(result.success)
        assertTrue(result.timedOut)
        assertTrue(result.output.contains("codemode"))
    }
}
