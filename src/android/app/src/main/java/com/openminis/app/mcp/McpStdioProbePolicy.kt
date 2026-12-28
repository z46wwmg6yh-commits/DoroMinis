package com.openminis.app.mcp

import org.json.JSONObject

/**
 * [Doro fusion / MCP stdio] Pure half of the one-shot stdio probe: build the
 * shell line that pipes `initialize` → `notifications/initialized` →
 * `tools/list` into the server command and closes stdin, and parse whatever
 * JSON-RPC lines come back.
 *
 * Nothing here starts a process or touches Android, so the command text and
 * the parser are unit-testable.
 */
object McpStdioProbePolicy {

    const val TIMEOUT_SECONDS = 8

    fun shellQuote(v: String): String = "'" + v.replace("'", "'\\''") + "'"

    fun initializeLine(): String = JSONObject()
        .put("jsonrpc", "2.0").put("id", 1).put("method", "initialize")
        .put(
            "params",
            JSONObject().put("protocolVersion", "2024-11-05")
                .put("capabilities", JSONObject())
                .put("clientInfo", JSONObject().put("name", "doro-minis").put("version", "1.0")),
        ).toString()

    fun initializedNotification(): String = JSONObject()
        .put("jsonrpc", "2.0").put("method", "notifications/initialized").toString()

    fun toolsListLine(): String = JSONObject()
        .put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list")
        .put("params", JSONObject()).toString()

    /**
     * `printf '%s\n' '<init>' '<notified>' '<tools/list>' | timeout 8s [env K=V] <cmd> <args...> 2>/dev/null`
     * The pipe closes stdin after the three lines, so a well-behaved server
     * answers and exits; `timeout` caps a hung one.
     */
    fun buildProbeCommand(
        command: String,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
        timeoutSeconds: Int = TIMEOUT_SECONDS,
    ): String? {
        val cmd = command.trim()
        if (cmd.isEmpty()) return null
        val lines = listOf(initializeLine(), initializedNotification(), toolsListLine())
        val printfArgs = lines.joinToString(" ") { shellQuote(it) }
        val envPart = if (env.isEmpty()) "" else "env " + env.entries.joinToString(" ") {
            "${it.key}=${shellQuote(it.value)}"
        } + " "
        val argsPart = if (args.isEmpty()) "" else " " + args.joinToString(" ") { shellQuote(it) }
        return "printf '%s\\n' $printfArgs | timeout ${timeoutSeconds}s ${envPart}${shellQuote(cmd)}$argsPart 2>/dev/null"
    }

    /** Turn the captured stdout into one human line. */
    fun parseOutput(raw: String?): String {
        val text = raw.orEmpty()
        if (text.isBlank()) return "stdio：没有任何输出（命令没跑起来，或服务器不支持这组握手）"
        var serverName = ""
        var tools: List<String>? = null
        var errorMsg: String? = null
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (!t.startsWith("{")) continue
            val o = runCatching { JSONObject(t) }.getOrNull() ?: continue
            val id = o.optInt("id", -1)
            if (id == 1) {
                o.optJSONObject("result")?.optJSONObject("serverInfo")?.let { si ->
                    val n = si.optString("name")
                    val v = si.optString("version")
                    if (n.isNotBlank()) serverName = if (v.isNotBlank()) "$n $v" else n
                }
            } else if (id == 2) {
                o.optJSONObject("error")?.let { e ->
                    errorMsg = e.optString("message").take(160)
                }
                o.optJSONObject("result")?.optJSONArray("tools")?.let { arr ->
                    tools = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }
                    }
                }
            }
        }
        val head = if (serverName.isNotEmpty()) "服务器 $serverName；" else ""
        return when {
            errorMsg != null -> "stdio：${head}tools/list 报错：$errorMsg"
            tools != null -> "stdio：$head" + if (tools.isEmpty()) "tools/list 返回 0 个工具" else "工具：" + tools.joinToString(", ").take(500)
            else -> "stdio：输出里没有 id=2 的 tools/list 响应（原始输出：" + text.trim().take(120) + "）"
        }
    }
}
