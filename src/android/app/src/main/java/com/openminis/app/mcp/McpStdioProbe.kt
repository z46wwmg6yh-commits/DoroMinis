package com.openminis.app.mcp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / MCP stdio] One-shot, user-triggered probe of a stdio MCP
 * server: pipes `initialize` + `notifications/initialized` + `tools/list` into
 * the configured command through the sandbox shell and reads the JSON-RPC
 * lines back. No daemon, no session kept, no tool is invoked.
 */
object McpStdioProbe {

    suspend fun probe(
        context: Context,
        command: String,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val line = McpStdioProbePolicy.buildProbeCommand(command, args, env)
            ?: return@withContext "stdio：没有配置 command"
        try {
            val result = com.openminis.app.sandbox.ShellExecutor.execute(
                context = context,
                command = line,
                timeout = (McpStdioProbePolicy.TIMEOUT_SECONDS + 5) * 1000L,
            )
            McpStdioProbePolicy.parseOutput(result.output)
        } catch (e: Exception) {
            "stdio 失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }
}
