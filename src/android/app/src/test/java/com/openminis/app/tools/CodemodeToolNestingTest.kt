package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The self-recursion guard and the bridge's honest refusals. No sandbox run. */
class CodemodeToolNestingTest {

    private val ok: suspend (String, String) -> ToolExecutionResult =
        { _, _ -> ToolExecutionResult("ok", true) }
    private val fails: suspend (String, String) -> ToolExecutionResult =
        { _, _ -> ToolExecutionResult("boom", false) }

    @Test
    fun guardTracksFramesPerThreadAndResets() {
        assertFalse(CodemodeTool.NestingGuard.insideScript())
        CodemodeTool.NestingGuard.enter()
        CodemodeTool.NestingGuard.enter()
        assertTrue(CodemodeTool.NestingGuard.insideScript())
        CodemodeTool.NestingGuard.exit()
        assertTrue(CodemodeTool.NestingGuard.insideScript())
        CodemodeTool.NestingGuard.exit()
        assertFalse(CodemodeTool.NestingGuard.insideScript())
        // An unbalanced exit must not leave a negative depth that would
        // swallow a later enter.
        CodemodeTool.NestingGuard.exit()
        assertFalse(CodemodeTool.NestingGuard.insideScript())
    }

    @Test
    fun nestedCodemodeCallIsRefusedWithoutInvoking() {
        var invoked = false
        val bridge = CodemodeTool.ExecutorBridge(
            { _, _ -> invoked = true; ToolExecutionResult("ok", true) },
            setOf(CodemodeTool.NAME, "file_read"),
        )
        CodemodeTool.NestingGuard.enter()
        try {
            assertEquals(CodemodeTool.nestingRefusal(), bridge.callTool(CodemodeTool.NAME, "{}"))
        } finally {
            CodemodeTool.NestingGuard.exit()
        }
        assertFalse(invoked)
    }

    @Test
    fun bridgeReportsSuccessAndFailureInTheScriptConvention() {
        val bridge = CodemodeTool.ExecutorBridge(ok, setOf("file_read"))
        assertEquals(setOf("file_read"), bridge.callableToolNames())
        assertEquals("ok", bridge.callTool("file_read", "{}"))
        val failing = CodemodeTool.ExecutorBridge(fails, setOf("file_read"))
        assertEquals("ERROR: boom", failing.callTool("file_read", "{}"))
    }
}
