package com.openminis.app.mcp.server

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * [P6/local-mcp-server] Pure JSON-RPC 2.0 dispatcher for the read-only local
 * MCP server. No Android imports; the only side effects are reads under the
 * workspace root via [McpWorkspace].
 *
 * Whitelist (the ONLY tools this server exposes — deliberately NOT the agent
 * tool registry, so no shell / file write / UI automation / model / session /
 * credential / network tool can ever be reached from here):
 *   health, workspace_summary, workspace_read
 */
object McpJsonRpc {
    const val SERVER_NAME = "dorominis-local-mcp"
    const val SERVER_VERSION = "1.0-doro.17"
    const val PROTOCOL_VERSION = "2025-06-18"

    private val SUPPORTED_PROTOCOLS = setOf(PROTOCOL_VERSION, "2025-03-26", "2024-11-05")

    val TOOL_NAMES: List<String> = listOf("health", "workspace_summary", "workspace_read")

    /** Everything the dispatcher needs that is not pure: root, clock, uptime. */
    class Context(
        val root: File,
        val startedAtMillis: Long,
        val now: () -> Long = { System.currentTimeMillis() },
    )

    fun toolListJson(): JSONArray {
        val tools = JSONArray()
        tools.put(
            JSONObject()
                .put("name", "health")
                .put(
                    "description",
                    "Report whether this local read-only MCP server is alive. Returns status, " +
                        "server name/version and uptime. Takes no arguments.",
                )
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()).put("additionalProperties", false)),
        )
        tools.put(
            JSONObject()
                .put("name", "workspace_summary")
                .put(
                    "description",
                    "List files and folders in the shared read-only workspace, limited to 3 levels " +
                        "and 200 entries. Relative paths only; symlinks are skipped.",
                )
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "path",
                                    JSONObject().put("type", "string")
                                        .put("description", "Optional relative sub-directory. Omit for the workspace root."),
                                )
                                .put(
                                    "max_entries",
                                    JSONObject().put("type", "integer")
                                        .put("description", "Entry cap, 1..200 (default 200)."),
                                ),
                        )
                        .put("additionalProperties", false),
                ),
        )
        tools.put(
            JSONObject()
                .put("name", "workspace_read")
                .put(
                    "description",
                    "Read a UTF-8 text file from the shared read-only workspace. Relative paths only, " +
                        "no absolute paths, no '..', symlinks refused, at most 256 KiB read from disk " +
                        "and 48000 characters / 2000 lines returned.",
                )
                .put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "path",
                                    JSONObject().put("type", "string")
                                        .put("description", "Relative path inside the workspace, e.g. notes.md."),
                                )
                                .put(
                                    "max_bytes",
                                    JSONObject().put("type", "integer")
                                        .put("description", "Optional byte cap, 1..262144."),
                                ),
                        )
                        .put("required", JSONArray().put("path"))
                        .put("additionalProperties", false),
                ),
        )
        return tools
    }

    private fun error(id: Any?, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id ?: JSONObject.NULL)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()

    private fun result(id: Any?, result: JSONObject): String =
        JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("result", result).toString()

    /**
     * Handles one HTTP POST body. Returns the JSON-RPC response text, or null
     * when the message was a notification (the HTTP layer answers 202 with no
     * body in that case).
     */
    fun handle(rawBody: String, ctx: Context): String? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return error(null, -32700, "Parse error: empty body")
        if (trimmed.startsWith("[")) {
            // Batches are not supported on purpose; JSON-RPC allows rejecting them.
            return error(null, -32600, "Invalid Request: batch requests are not supported")
        }
        val obj = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return error(null, -32700, "Parse error")
        }
        val version = obj.optString("jsonrpc", "")
        val method = obj.opt("method") as? String
        if (version != "2.0" || method == null || method.isEmpty()) {
            return error(idOf(obj), -32600, "Invalid Request")
        }
        val hasId = obj.has("id")
        val id = idOf(obj)
        if (!hasId || method.startsWith("notifications/")) {
            // Notifications (and anything unknown that carries no id) are accepted
            // silently; the spec forbids replying to them.
            return null
        }
        val params = obj.optJSONObject("params")
        return try {
            when (method) {
                "initialize" -> result(id, initializeResult(params))
                "ping" -> result(id, JSONObject())
                "tools/list" -> result(id, JSONObject().put("tools", toolListJson()))
                "tools/call" -> callTool(id, params, ctx)
                else -> error(id, -32601, "Method not found: $method")
            }
        } catch (t: Throwable) {
            // Never leak internals (paths, stack) to the client.
            error(id, -32603, "Internal error")
        }
    }

    private fun idOf(obj: JSONObject): Any? {
        if (!obj.has("id")) return null
        val raw = obj.opt("id")
        return when (raw) {
            null, JSONObject.NULL -> null
            is String, is Number -> raw
            else -> null
        }
    }

    private fun initializeResult(params: JSONObject?): JSONObject {
        val requested = params?.optString("protocolVersion", "").orEmpty()
        val version = if (requested in SUPPORTED_PROTOCOLS) requested else PROTOCOL_VERSION
        return JSONObject()
            .put("protocolVersion", version)
            .put(
                "capabilities",
                JSONObject().put("tools", JSONObject().put("listChanged", false)),
            )
            .put(
                "serverInfo",
                JSONObject().put("name", SERVER_NAME).put("version", SERVER_VERSION),
            )
            .put(
                "instructions",
                "Read-only access to a single shared workspace folder on this device. " +
                    "Tools: health, workspace_summary, workspace_read. No shell, no writes, " +
                    "no UI control, no credentials, no network.",
            )
    }

    private fun callTool(id: Any?, params: JSONObject?, ctx: Context): String {
        val toolParams = params ?: return error(id, -32602, "Invalid params: missing params")
        val name = toolParams.opt("name") as? String
        if (name.isNullOrEmpty()) return error(id, -32602, "Invalid params: missing tool name")
        if (name !in TOOL_NAMES) return error(id, -32602, "Invalid params: unknown tool")
        val rawArgs = toolParams.opt("arguments")
        val args: JSONObject = when (rawArgs) {
            null, JSONObject.NULL -> JSONObject()
            is JSONObject -> rawArgs
            else -> return error(id, -32602, "Invalid params: arguments must be an object")
        }
        // Shape check before the whitelist dispatch so a malformed argument
        // never reaches the file system.
        val content: String = when (name) {
            "health" -> healthJson(ctx)
            "workspace_summary" -> {
                val path = stringArg(args, "path")
                    ?: return error(id, -32602, "Invalid params: path must be a string")
                val maxEntries = intArg(args, "max_entries")
                    ?: return error(id, -32602, "Invalid params: max_entries must be an integer")
                summaryJson(ctx, path, maxEntries)
            }
            "workspace_read" -> {
                val path = stringArg(args, "path")
                if (path.isNullOrEmpty()) return error(id, -32602, "Invalid params: path is required and must be a string")
                val maxBytes = intArg(args, "max_bytes")
                    ?: return error(id, -32602, "Invalid params: max_bytes must be an integer")
                readJson(ctx, path, maxBytes)
            }
            else -> return error(id, -32602, "Invalid params: unknown tool")
        }
        return result(
            id,
            JSONObject()
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", content)))
                .put("isError", false),
        )
    }

    /** Optional string arg: null = wrong type, "" = absent. */
    private fun stringArg(args: JSONObject, key: String): String? {
        if (!args.has(key)) return ""
        val v = args.opt(key)
        if (v == null || v == JSONObject.NULL) return ""
        return v as? String ?: return null
    }

    /** Optional int arg: null = wrong type, [Int.MIN_VALUE] = absent. */
    private fun intArg(args: JSONObject, key: String): Int? {
        if (!args.has(key)) return Int.MIN_VALUE
        val v = args.opt(key)
        if (v == null || v == JSONObject.NULL) return Int.MIN_VALUE
        return when (v) {
            is Int -> v
            is Long -> if (v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) v.toInt() else null
            is Number -> v.toDouble().let { d ->
                if (d == Math.floor(d) && !d.isInfinite() && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) d.toInt() else null
            }
            else -> null
        }
    }

    private fun healthJson(ctx: Context): String {
        val uptime = (ctx.now() - ctx.startedAtMillis).coerceAtLeast(0)
        return JSONObject()
            .put("status", "ok")
            .put("server", SERVER_NAME)
            .put("version", SERVER_VERSION)
            .put("read_only", true)
            .put("tools", JSONArray(TOOL_NAMES))
            .put("workspace_ready", McpWorkspace.canonicalRoot(ctx.root) != null)
            .put("uptime_ms", uptime)
            .toString()
    }

    private fun summaryJson(ctx: Context, path: String, maxEntries: Int): String {
        val cap = if (maxEntries == Int.MIN_VALUE) McpWorkspace.MAX_SUMMARY_ENTRIES else maxEntries
        val outcome = McpWorkspace.summarize(ctx.root, path.ifEmpty { null }, cap)
        if (!outcome.ok) {
            return JSONObject().put("ok", false).put("error", outcome.error ?: "failed").toString()
        }
        val entries = JSONArray()
        for (e in outcome.entries) {
            entries.put(
                JSONObject()
                    .put("path", e.path)
                    .put("type", if (e.directory) "dir" else "file")
                    .put("size", e.size),
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("path", outcome.relative)
            .put("entries", entries)
            .put("file_count", outcome.fileCount)
            .put("dir_count", outcome.directoryCount)
            .put("total_bytes", outcome.totalBytes)
            .put("truncated", outcome.truncated)
            .toString()
    }

    private fun readJson(ctx: Context, path: String, maxBytes: Int): String {
        val cap = if (maxBytes == Int.MIN_VALUE) McpWorkspace.MAX_READ_BYTES else maxBytes
        val outcome = McpWorkspace.readText(ctx.root, path, maxBytes = cap)
        if (!outcome.ok) {
            return JSONObject()
                .put("ok", false)
                .put("path", outcome.relative)
                .put("error", outcome.error ?: "failed")
                .toString()
        }
        return JSONObject()
            .put("ok", true)
            .put("path", outcome.relative)
            .put("bytes_read", outcome.bytesRead)
            .put("total_bytes", outcome.totalBytes)
            .put("lines", outcome.linesReturned)
            .put("truncated", outcome.truncated)
            .put("content", outcome.content ?: "")
            .toString()
    }
}
