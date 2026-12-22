package com.openminis.app.mcp.server

import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * [P6/local-mcp-server] Pure HTTP front-door rules for the local MCP server
 * (no Android imports, no sockets): given a parsed request and the expected
 * token it says what status/body to send. [LocalMcpServer] owns the socket.
 *
 * Rules:
 *  - only `POST /mcp` (GET/HEAD/anything else → 405 with `Allow: POST`; there
 *    is deliberately NO unauthenticated health endpoint — health lives behind
 *    the Bearer token as a JSON-RPC tool);
 *  - any other path → 404;
 *  - `Authorization: Bearer <token>` is required, compared in constant time;
 *    missing / wrong / blank configured token → 401, body carries no hint
 *    about the expected value;
 *  - body cap [MAX_BODY_BYTES] → 413;
 *  - a JSON-RPC notification (no id) → 202 with an empty body;
 *  - a JSON-RPC reply → 200 `application/json; charset=utf-8`.
 */
object McpHttp {
    const val ENDPOINT_PATH = "/mcp"
    const val MAX_BODY_BYTES = 64 * 1024
    const val MAX_HEADER_BYTES = 8 * 1024
    const val MAX_HEADER_COUNT = 40
    const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
    private const val BEARER_PREFIX = "bearer "

    data class Reply(
        val status: Int,
        val body: String,
        val contentType: String = JSON_CONTENT_TYPE,
        val allow: String? = null,
    )

    /** Constant-time bearer check. A blank [expected] can never authorise. */
    fun authorized(authHeader: String?, expected: String): Boolean {
        if (expected.isEmpty()) return false
        val header = authHeader?.trim() ?: return false
        if (header.length <= BEARER_PREFIX.length) return false
        if (!header.regionMatches(0, BEARER_PREFIX, 0, BEARER_PREFIX.length, ignoreCase = true)) return false
        val presented = header.substring(BEARER_PREFIX.length).trim()
        if (presented.isEmpty()) return false
        return java.security.MessageDigest.isEqual(
            presented.toByteArray(StandardCharsets.UTF_8),
            expected.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun jsonError(status: Int, message: String, allow: String? = null): Reply =
        Reply(status, JSONObject().put("error", message).toString(), allow = allow)

    /** Strips query/fragment and collapses a trailing slash. */
    fun normalizePath(rawTarget: String): String {
        val noQuery = rawTarget.substringBefore('?').substringBefore('#')
        return if (noQuery.length > 1 && noQuery.endsWith("/")) noQuery.trimEnd('/').ifEmpty { "/" } else noQuery
    }

    fun handle(
        method: String,
        target: String,
        headers: Map<String, String>,
        body: ByteArray,
        expectedToken: String,
        root: File,
        startedAtMillis: Long,
        now: () -> Long = { System.currentTimeMillis() },
    ): Reply {
        val path = normalizePath(target)
        val verb = method.trim().uppercase()
        if (path != ENDPOINT_PATH) return jsonError(404, "not found")
        if (verb != "POST") return jsonError(405, "method not allowed; use POST /mcp", allow = "POST")
        if (expectedToken.isEmpty()) return jsonError(503, "server token not configured")
        val auth = headers.entries.firstOrNull { it.key.equals("authorization", ignoreCase = true) }?.value
        if (!authorized(auth, expectedToken)) return jsonError(401, "unauthorized")
        if (body.size > MAX_BODY_BYTES) return jsonError(413, "request body too large")
        if (body.isEmpty()) return jsonError(400, "empty body")
        val text = String(body, StandardCharsets.UTF_8)
        val response: String? = try {
            McpJsonRpc.handle(text, McpJsonRpc.Context(root, startedAtMillis, now))
        } catch (_: Throwable) {
            return jsonError(500, "internal error")
        }
        if (response == null) return Reply(202, "")
        return Reply(200, response)
    }
}
