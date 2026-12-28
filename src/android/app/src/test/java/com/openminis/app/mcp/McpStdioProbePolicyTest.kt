package com.openminis.app.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / MCP stdio] Pure JVM tests for the one-shot stdio probe. */
class McpStdioProbePolicyTest {

    @Test
    fun blankCommandYieldsNoLine() {
        assertNull(McpStdioProbePolicy.buildProbeCommand("  "))
    }

    @Test
    fun commandPipesThreeJsonLinesAndQuotesArgs() {
        val line = McpStdioProbePolicy.buildProbeCommand(
            "npx", listOf("-y", "server-filesystem", "/root"), mapOf("KEY" to "a b"),
        )!!
        assertTrue(line.startsWith("printf '%s\\n' "))
        assertTrue(line.contains("timeout 8s"))
        assertTrue(line.contains("env KEY='a b' "))
        assertTrue(line.contains("'npx' '-y' 'server-filesystem' '/root'"))
        assertTrue(line.endsWith("2>/dev/null"))
        assertTrue(line.contains("\"method\":\"initialize\""))
        assertTrue(line.contains("notifications/initialized"))
        assertTrue(line.contains("\"method\":\"tools/list\""))
    }

    @Test
    fun parsesServerInfoAndToolNames() {
        val out = listOf(
            "starting server...",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"serverInfo\":{\"name\":\"demo\",\"version\":\"1.2\"}}}",
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"alpha\"},{\"name\":\"beta\"}]}}",
        ).joinToString("\n")
        val msg = McpStdioProbePolicy.parseOutput(out)
        assertTrue(msg.contains("demo 1.2"))
        assertTrue(msg.contains("alpha, beta"))
    }

    @Test
    fun reportsJsonRpcErrorAndEmptyAndNoResponse() {
        val err = McpStdioProbePolicy.parseOutput(
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}",
        )
        assertTrue(err.contains("报错") && err.contains("Method not found"))

        val none = McpStdioProbePolicy.parseOutput(
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[]}}",
        )
        assertTrue(none.contains("0 个工具"))

        assertTrue(McpStdioProbePolicy.parseOutput("").contains("没有任何输出"))
        assertTrue(McpStdioProbePolicy.parseOutput("garbage line").contains("没有 id=2"))
    }

    @Test
    fun shellQuoteEscapesSingleQuotes() {
        assertEquals("'it'\\''s'", McpStdioProbePolicy.shellQuote("it's"))
    }
}
