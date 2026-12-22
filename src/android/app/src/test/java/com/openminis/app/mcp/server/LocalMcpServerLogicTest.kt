package com.openminis.app.mcp.server

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * [P6/local-mcp-server] Pure-JVM tests for the read-only local MCP server
 * policy: tool whitelist, JSON-RPC error shapes, path traversal / absolute /
 * encoded / NUL / symlink escape, read size+char+line caps, and the HTTP
 * front-door status codes incl. a wrong bearer token.
 *
 * No Android APIs are touched, so these run as plain JUnit tests.
 */
class LocalMcpServerLogicTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var ctx: McpJsonRpc.Context
    private val token = "test-token-0123456789abcdef"

    @Before
    fun setUp() {
        root = tmp.newFolder("workspace")
        File(root, "notes.md").writeText("# notes\nhello\nworld\n")
        File(root, "sub").mkdirs()
        File(root, "sub/deep.txt").writeText("deep content")
        ctx = McpJsonRpc.Context(root = root, startedAtMillis = 1_000L, now = { 2_500L })
    }

    private fun rpc(body: String, context: McpJsonRpc.Context = ctx): JSONObject? =
        McpJsonRpc.handle(body, context)?.let { JSONObject(it) }

    private fun call(name: String, args: JSONObject? = null): JSONObject {
        val params = JSONObject().put("name", name)
        if (args != null) params.put("arguments", args)
        val req = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 7)
            .put("method", "tools/call")
            .put("params", params)
        val reply = rpc(req.toString())
        assertNotNull(reply)
        assertFalse("tool call must succeed at the JSON-RPC layer", reply!!.has("error"))
        val text = reply.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text")
        return JSONObject(text)
    }

    // ── whitelist ────────────────────────────────────────────────────────────

    @Test
    fun toolsListIsExactlyTheThreeReadOnlyTools() {
        val reply = rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        val names = reply!!.getJSONObject("result").getJSONArray("tools")
            .let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("name") } }
        assertEquals(listOf("health", "workspace_summary", "workspace_read"), names)
        assertEquals(names, McpJsonRpc.TOOL_NAMES)
    }

    @Test
    fun unknownOrDangerousToolsAreRefusedWithInvalidParams() {
        for (name in listOf("shell", "workspace_write", "file_write", "ui_action", "read_image", "env_var", "health ")) {
            val params = JSONObject().put("name", name).put("arguments", JSONObject())
            val req = JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/call").put("params", params)
            val reply = rpc(req.toString())!!
            assertEquals("tool $name must be rejected", -32602, reply.getJSONObject("error").getInt("code"))
            assertFalse(reply.has("result"))
        }
    }

    @Test
    fun toolNamesAreCaseSensitive() {
        val params = JSONObject().put("name", "Health")
        val req = JSONObject().put("jsonrpc", "2.0").put("id", 3).put("method", "tools/call").put("params", params)
        assertEquals(-32602, rpc(req.toString())!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun missingToolNameIsInvalidParams() {
        val req = JSONObject().put("jsonrpc", "2.0").put("id", 4).put("method", "tools/call")
            .put("params", JSONObject())
        assertEquals(-32602, rpc(req.toString())!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun nonObjectArgumentsAreInvalidParams() {
        val params = JSONObject().put("name", "health").put("arguments", JSONArray().put("x"))
        val req = JSONObject().put("jsonrpc", "2.0").put("id", 5).put("method", "tools/call").put("params", params)
        assertEquals(-32602, rpc(req.toString())!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun workspaceReadRequiresAPath() {
        val params = JSONObject().put("name", "workspace_read").put("arguments", JSONObject())
        val req = JSONObject().put("jsonrpc", "2.0").put("id", 6).put("method", "tools/call").put("params", params)
        assertEquals(-32602, rpc(req.toString())!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun wrongArgumentTypesAreInvalidParams() {
        val missing = JSONObject().put("jsonrpc", "2.0").put("id", 8).put("method", "tools/call")
            .put("params", JSONObject().put("name", "workspace_read").put("arguments", JSONObject().put("path", 42)))
        assertEquals(-32602, rpc(missing.toString())!!.getJSONObject("error").getInt("code"))
        val badCap = JSONObject().put("jsonrpc", "2.0").put("id", 9).put("method", "tools/call")
            .put(
                "params",
                JSONObject().put("name", "workspace_read")
                    .put("arguments", JSONObject().put("path", "notes.md").put("max_bytes", "lots")),
            )
        assertEquals(-32602, rpc(badCap.toString())!!.getJSONObject("error").getInt("code"))
    }

    // ── JSON-RPC protocol shapes ─────────────────────────────────────────────

    @Test
    fun parseErrorOnGarbageAndEmptyBody() {
        assertEquals(-32700, rpc("not json at all")!!.getJSONObject("error").getInt("code"))
        assertEquals(-32700, rpc("   ")!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun invalidRequestShapes() {
        // wrong version
        val wrongVersion = rpc("""{"jsonrpc":"1.0","id":1,"method":"ping"}""")!!
        assertEquals(-32600, wrongVersion.getJSONObject("error").getInt("code"))
        // missing method
        val noMethod = rpc("""{"jsonrpc":"2.0","id":1}""")!!
        assertEquals(-32600, noMethod.getJSONObject("error").getInt("code"))
        // batch arrays are refused
        val batch = rpc("""[{"jsonrpc":"2.0","id":1,"method":"ping"}]""")!!
        assertEquals(-32600, batch.getJSONObject("error").getInt("code"))
        // non-string method
        val badMethod = rpc("""{"jsonrpc":"2.0","id":1,"method":5}""")!!
        assertEquals(-32600, badMethod.getJSONObject("error").getInt("code"))
    }

    @Test
    fun unknownMethodIsMethodNotFound() {
        val reply = rpc("""{"jsonrpc":"2.0","id":11,"method":"resources/list"}""")!!
        assertEquals(-32601, reply.getJSONObject("error").getInt("code"))
        assertEquals(11, reply.getInt("id"))
        assertEquals("2.0", reply.getString("jsonrpc"))
    }

    @Test
    fun notificationsProduceNoBody() {
        assertNull(rpc("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        assertNull(rpc("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":1}}"""))
        // an id-less request is also answered with silence, never a reply
        assertNull(rpc("""{"jsonrpc":"2.0","method":"tools/list"}"""))
    }

    @Test
    fun initializeNegotiatesProtocolAndAnnouncesOnlyTools() {
        val reply = rpc(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""",
        )!!
        val result = reply.getJSONObject("result")
        assertEquals("2025-06-18", result.getString("protocolVersion"))
        assertEquals(McpJsonRpc.SERVER_NAME, result.getJSONObject("serverInfo").getString("name"))
        val caps = result.getJSONObject("capabilities")
        assertTrue(caps.has("tools"))
        // no resources / prompts / sampling / roots capabilities are advertised
        assertEquals(1, caps.length())

        val unknownVersion = rpc(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""",
        )!!
        assertEquals(
            McpJsonRpc.PROTOCOL_VERSION,
            unknownVersion.getJSONObject("result").getString("protocolVersion"),
        )
    }

    @Test
    fun pingReturnsEmptyResult() {
        val reply = rpc("""{"jsonrpc":"2.0","id":12,"method":"ping"}""")!!
        assertEquals(0, reply.getJSONObject("result").length())
        assertEquals(12, reply.getInt("id"))
    }

    // ── workspace tools ──────────────────────────────────────────────────────

    @Test
    fun healthReportsItselfWithoutPaths() {
        val body = call("health")
        assertEquals("ok", body.getString("status"))
        assertTrue(body.getBoolean("read_only"))
        assertEquals(1500L, body.getLong("uptime_ms"))
        assertTrue(body.getBoolean("workspace_ready"))
        for (key in body.keys()) {
            assertFalse("health must not leak a path", key == "root" || key == "path")
        }
    }

    @Test
    fun workspaceReadReturnsFileContent() {
        val body = call("workspace_read", JSONObject().put("path", "notes.md"))
        assertTrue(body.getBoolean("ok"))
        assertEquals("notes.md", body.getString("path"))
        assertEquals("# notes\nhello\nworld\n", body.getString("content"))
        assertFalse(body.getBoolean("truncated"))
    }

    @Test
    fun workspaceReadAcceptsNestedRelativePath() {
        val body = call("workspace_read", JSONObject().put("path", "sub/deep.txt"))
        assertTrue(body.getBoolean("ok"))
        assertEquals("sub/deep.txt", body.getString("path"))
        assertEquals("deep content", body.getString("content"))
    }

    @Test
    fun workspaceSummaryListsEntriesAndSkipsSymlinks() {
        // a symlink pointing outside the root must never be listed or followed
        val outside = tmp.newFolder("outside")
        File(outside, "secret.txt").writeText("TOP SECRET")
        Files.createSymbolicLink(File(root, "escape.txt").toPath(), File(outside, "secret.txt").toPath())
        Files.createSymbolicLink(File(root, "escape-dir").toPath(), outside.toPath())

        val body = call("workspace_summary")
        assertTrue(body.getBoolean("ok"))
        val paths = body.getJSONArray("entries").let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it).getString("path") }
        }
        assertTrue(paths.contains("notes.md"))
        assertTrue(paths.contains("sub"))
        assertTrue(paths.contains("sub/deep.txt"))
        assertFalse("symlinked file must be skipped", paths.any { it.startsWith("escape") })
        assertFalse(body.toString().contains("TOP SECRET"))
    }

    @Test
    fun workspaceSummaryHonoursEntryCap() {
        for (i in 0 until 12) File(root, "f$i.txt").writeText("x")
        val body = call("workspace_summary", JSONObject().put("max_entries", 3))
        assertTrue(body.getBoolean("ok"))
        assertEquals(3, body.getJSONArray("entries").length())
        assertTrue(body.getBoolean("truncated"))
    }

    // ── path policy ──────────────────────────────────────────────────────────

    @Test
    fun sanitizeRejectsTraversalAbsoluteControlAndEmptySegments() {
        val bad = listOf(
            "../secret.txt",
            "sub/../../secret.txt",
            "..",
            ".",
            "./notes.md",
            "/etc/passwd",
            "/",
            "a//b",
            "sub\\..\\notes.md",
            "notes\u0000.md",
            "C:\\Windows\\win.ini",
            "line\nbreak",
            "x".repeat(McpWorkspace.MAX_PATH_LENGTH + 1),
        )
        for (path in bad) {
            assertNull("must reject: $path", McpWorkspace.sanitizeRelativePath(path))
        }
        assertEquals(listOf("notes.md"), McpWorkspace.sanitizeRelativePath("notes.md"))
        assertEquals(listOf("notes.md"), McpWorkspace.sanitizeRelativePath("notes.md/"))
        assertEquals(listOf("sub", "deep.txt"), McpWorkspace.sanitizeRelativePath("sub/deep.txt"))
        assertEquals(emptyList<String>(), McpWorkspace.sanitizeRelativePath("", allowBlank = true))
        assertNull(McpWorkspace.sanitizeRelativePath("", allowBlank = false))
    }

    @Test
    fun encodedTraversalStaysALiteralName() {
        // no percent-decoding happens anywhere, so "%2e%2e" is just a file name
        assertEquals(listOf("%2e%2e", "secret.txt"), McpWorkspace.sanitizeRelativePath("%2e%2e/secret.txt"))
        val outcome = McpWorkspace.readText(root, "%2e%2e/secret.txt")
        assertFalse(outcome.ok)
        assertEquals("not found", outcome.error)
    }

    @Test
    fun resolveRejectsTraversalAbsoluteNulAndDirectories() {
        val outside = tmp.newFolder("outside2")
        val secret = File(outside, "secret.txt").apply { writeText("nope") }

        assertTrue(McpWorkspace.resolve(root, "../outside2/secret.txt") is McpWorkspace.Resolution.Rejected)
        assertTrue(McpWorkspace.resolve(root, secret.absolutePath) is McpWorkspace.Resolution.Rejected)
        assertTrue(McpWorkspace.resolve(root, "/etc/hosts") is McpWorkspace.Resolution.Rejected)
        assertTrue(McpWorkspace.resolve(root, "notes\u0000.md") is McpWorkspace.Resolution.Rejected)
        assertTrue(McpWorkspace.resolve(root, "missing.txt") is McpWorkspace.Resolution.Rejected)
        // a directory resolves but is not readable as a file
        val dir = McpWorkspace.resolve(root, "sub")
        assertTrue(dir is McpWorkspace.Resolution.Ok)
        assertFalse(McpWorkspace.readText(root, "sub").ok)
    }

    @Test
    fun symlinkedFileAndSymlinkedDirectoryAreRefused() {
        val outside = tmp.newFolder("outside3")
        File(outside, "secret.txt").writeText("TOP SECRET CONTENT")
        Files.createSymbolicLink(File(root, "link.txt").toPath(), File(outside, "secret.txt").toPath())
        Files.createSymbolicLink(File(root, "linkdir").toPath(), outside.toPath())

        val fileOutcome = McpWorkspace.readText(root, "link.txt")
        assertFalse(fileOutcome.ok)
        assertNull(fileOutcome.content)

        val dirOutcome = McpWorkspace.readText(root, "linkdir/secret.txt")
        assertFalse(dirOutcome.ok)
        assertNull(dirOutcome.content)

        val inRoot = File(root, "inroot.txt").apply { writeText("inside") }
        Files.createSymbolicLink(File(root, "inlink.txt").toPath(), inRoot.toPath())
        val inLinkOutcome = McpWorkspace.readText(root, "inlink.txt")
        assertFalse("even an in-root symlink is refused", inLinkOutcome.ok)

        // and via the JSON-RPC layer too
        val body = call("workspace_read", JSONObject().put("path", "link.txt"))
        assertFalse(body.getBoolean("ok"))
        assertFalse(body.toString().contains("TOP SECRET"))
    }

    @Test
    fun workspaceReadThroughRpcRejectsTraversalAndAbsolute() {
        for (path in listOf("../outside/secret.txt", "/etc/hosts", "sub/../../secret.txt", "notes\u0000.md")) {
            val body = call("workspace_read", JSONObject().put("path", path))
            assertFalse("must refuse $path", body.getBoolean("ok"))
            assertFalse(body.has("content"))
        }
    }

    // ── size / line / binary caps ────────────────────────────────────────────

    @Test
    fun readIsCappedByBytesAndReportsTruncation() {
        File(root, "big.txt").writeText("a".repeat(10_000))
        val outcome = McpWorkspace.readText(root, "big.txt", maxBytes = 1000)
        assertTrue(outcome.ok)
        assertEquals(1000, outcome.bytesRead)
        assertEquals(10_000L, outcome.totalBytes)
        assertTrue(outcome.truncated)
        assertEquals(1000, outcome.content!!.length)
    }

    @Test
    fun maxBytesArgumentIsClampedToTheHardCap() {
        File(root, "huge.txt").writeText("b".repeat(McpWorkspace.MAX_READ_BYTES + 5_000))
        val body = call("workspace_read", JSONObject().put("path", "huge.txt").put("max_bytes", Int.MAX_VALUE))
        assertTrue(body.getBoolean("ok"))
        assertEquals(McpWorkspace.MAX_READ_BYTES, body.getInt("bytes_read"))
        assertTrue(body.getBoolean("truncated"))
        // default is the same hard cap
        val defaultOutcome = McpWorkspace.readText(root, "huge.txt")
        assertEquals(McpWorkspace.MAX_READ_BYTES, defaultOutcome.bytesRead)
    }

    @Test
    fun readIsCappedByCharsAndLines() {
        File(root, "lines.txt").writeText((1..50).joinToString("\n") { "line$it" })
        val byLines = McpWorkspace.readText(root, "lines.txt", maxLines = 5)
        assertTrue(byLines.ok)
        assertEquals(5, byLines.linesReturned)
        assertTrue(byLines.truncated)
        assertEquals("line1\nline2\nline3\nline4\nline5", byLines.content)

        File(root, "wide.txt").writeText("c".repeat(500))
        val byChars = McpWorkspace.readText(root, "wide.txt", maxChars = 200)
        assertEquals(200, byChars.content!!.length)
        assertTrue(byChars.truncated)
    }

    @Test
    fun binaryFilesAreRefused() {
        File(root, "blob.bin").writeBytes(byteArrayOf(1, 2, 3, 0, 4, 5))
        val outcome = McpWorkspace.readText(root, "blob.bin")
        assertFalse(outcome.ok)
        assertEquals("binary file not supported", outcome.error)
        assertNull(outcome.content)
    }

    @Test
    fun missingWorkspaceRootIsReportedNotCreated() {
        val gone = File(tmp.root, "does-not-exist")
        val outcome = McpWorkspace.readText(gone, "notes.md")
        assertFalse(outcome.ok)
        assertEquals("workspace root is not available", outcome.error)
        assertFalse(gone.exists())
    }

    @Test
    fun rootNameOnlyAcceptsASinglePlainSegment() {
        assertEquals("doro-mcp", McpWorkspace.rootName(null))
        assertEquals("doro-mcp", McpWorkspace.rootName("   "))
        assertEquals("doro-mcp", McpWorkspace.rootName("../etc"))
        assertEquals("doro-mcp", McpWorkspace.rootName("a/b"))
        assertEquals("doro-mcp", McpWorkspace.rootName("a\\b"))
        assertEquals("doro-mcp", McpWorkspace.rootName(".."))
        assertEquals("doro-mcp", McpWorkspace.rootName("x".repeat(65)))
        assertEquals("my-notes", McpWorkspace.rootName("my-notes"))
        assertEquals("workspace_1", McpWorkspace.rootName(" workspace_1 "))
    }

    // ── HTTP front door ──────────────────────────────────────────────────────

    private fun post(
        body: String,
        auth: String? = "Bearer $token",
        path: String = "/mcp",
        method: String = "POST",
        expected: String = token,
        bytes: ByteArray? = null,
    ): McpHttp.Reply {
        val headers = if (auth == null) emptyMap() else mapOf("Authorization" to auth)
        return McpHttp.handle(
            method = method,
            target = path,
            headers = headers,
            body = bytes ?: body.toByteArray(StandardCharsets.UTF_8),
            expectedToken = expected,
            root = root,
            startedAtMillis = 1_000L,
            now = { 2_000L },
        )
    }

    @Test
    fun wrongOrMissingTokenIsUnauthorized() {
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = null).status)
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer nope").status)
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer ").status)
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = token).status)
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Basic $token").status)
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer ${token}x").status)
        // the 401 body must not echo the expected token
        assertFalse(post("{}", auth = null).body.contains(token))
    }

    @Test
    fun blankConfiguredTokenNeverAuthorises() {
        val reply = post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer ", expected = "")
        assertEquals(503, reply.status)
    }

    @Test
    fun bearerSchemeIsCaseInsensitiveAndTokenExact() {
        assertEquals(200, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "bearer $token").status)
        assertEquals(200, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer  $token ").status)
    }

    @Test
    fun onlyPostToTheMcpPathIsAccepted() {
        val get = post("", auth = null, method = "GET")
        assertEquals(405, get.status)
        assertEquals("POST", get.allow)
        assertEquals(405, post("", method = "PUT").status)
        assertEquals(405, post("", method = "HEAD").status)
        // GET is refused before any auth check, so it never leaks data existence
        assertEquals(404, post("", path = "/", method = "POST").status)
        assertEquals(404, post("", path = "/health", method = "GET").status)
        assertEquals(404, post("", path = "/mcp/extra", method = "POST").status)
    }

    @Test
    fun queryStringIsIgnoredForRouting() {
        val reply = post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", path = "/mcp?x=1")
        assertEquals(200, reply.status)
    }

    @Test
    fun oversizedAndEmptyBodiesAreRefused() {
        assertEquals(413, post("", bytes = ByteArray(McpHttp.MAX_BODY_BYTES + 1)).status)
        assertEquals(400, post("").status)
        // the cap is on bytes, not on JSON validity: a body at the cap is parsed
        val padded = """{"jsonrpc":"2.0","id":1,"method":"ping"}""" + " ".repeat(100)
        assertEquals(200, post(padded).status)
    }

    @Test
    fun notificationGets202WithNoBody() {
        val reply = post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(202, reply.status)
        assertEquals("", reply.body)
    }

    @Test
    fun validCallReturnsJsonRpcReply() {
        val reply = post("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        assertEquals(200, reply.status)
        assertTrue(reply.contentType.startsWith("application/json"))
        val json = JSONObject(reply.body)
        assertEquals(3, json.getJSONObject("result").getJSONArray("tools").length())
    }

    @Test
    fun malformedJsonStillReturns200WithJsonRpcParseError() {
        // JSON-RPC errors travel in the body; only transport-level problems use HTTP codes
        val reply = post("{oops")
        assertEquals(200, reply.status)
        assertEquals(-32700, JSONObject(reply.body).getJSONObject("error").getInt("code"))
    }

    @Test
    fun pathNormalisation() {
        assertEquals("/mcp", McpHttp.normalizePath("/mcp?token=abc"))
        assertEquals("/mcp", McpHttp.normalizePath("/mcp/"))
        assertEquals("/mcp", McpHttp.normalizePath("/mcp#frag"))
        assertEquals("/", McpHttp.normalizePath("/"))
    }

    @Test
    fun authorizedHelperRejectsEdgeCases() {
        assertFalse(McpHttp.authorized(null, token))
        assertFalse(McpHttp.authorized("", token))
        assertFalse(McpHttp.authorized("Bearer", token))
        assertFalse(McpHttp.authorized("Bearer $token", ""))
        assertTrue(McpHttp.authorized("Bearer $token", token))
        // a token that is only a prefix / suffix of the real one never passes
        assertFalse(McpHttp.authorized("Bearer ${token.dropLast(1)}", token))
        assertFalse(McpHttp.authorized("Bearer ${token}0", token))
    }
}
