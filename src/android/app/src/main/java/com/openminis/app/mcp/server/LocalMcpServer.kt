package com.openminis.app.mcp.server

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import com.openminis.app.util.EncryptedPrefsFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * [P6/local-mcp-server] First slice of DoroMinis' *outbound-facing* read-only
 * MCP server: a plain loopback HTTP listener that speaks Streamable-HTTP
 * JSON-RPC (`initialize` / `notifications/initialized` / `ping` / `tools/list`
 * / `tools/call`) for exactly three whitelisted tools — `health`,
 * `workspace_summary`, `workspace_read`.
 *
 * Boundaries (do not widen without a new design):
 *  - OFF by default. Nothing binds until the user flips the switch in
 *    Settings → MCP (an explicit opt-in stored in prefs).
 *  - Foreground-process only: a plain [ServerSocket] plus two daemon threads.
 *    No Service, no Activity, no BroadcastReceiver, no Intent, no wake lock —
 *    when the process dies the listener dies with it. No manifest change and
 *    no new permission (INTERNET is already declared by the host app).
 *  - Loopback only: binds `127.0.0.1:18790`. Nothing is reachable from the LAN.
 *  - Every request (except the 404/405 shape checks) needs
 *    `Authorization: Bearer <token>`; the token is 32 random bytes minted here
 *    (base64url, 43 chars) and stored ONLY in EncryptedSharedPreferences
 *    (`EncryptedPrefsFactory`). It is never logged, never printed, never sent
 *    anywhere; the UI shows it masked and copies it only on an explicit tap.
 *  - Request/connection limits: 8 KiB of headers, 40 headers, 5 s socket
 *    timeout, 64 KiB body, at most [MAX_CONCURRENT] requests in flight (a busy
 *    server answers 503 instead of queueing). Chunked request bodies are
 *    accepted up to the same 64 KiB cap.
 *  - No outbound network at all, no access to the agent tool registry /
 *    AgentTools / providers / sessions / credentials.
 *  - Never logs request bodies, headers or tokens.
 */
object LocalMcpServer {
    const val HOST = "127.0.0.1"
    const val PORT = 18790
    const val ENDPOINT_PATH = McpHttp.ENDPOINT_PATH
    const val MAX_CONCURRENT = 4
    const val REQUEST_TIMEOUT_MS = 5_000
    const val MAX_CHUNK_LINE = 256

    private const val TAG = "LocalMcpServer"
    private const val PREFS = "doro_mcp_server_local"
    private const val SECRET_PREFS = "doro_mcp_server_secret"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ROOT_NAME = "root_name"
    private const val KEY_TOKEN = "token"

    enum class Status { OFF, RUNNING, ERROR }

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _lastError = MutableStateFlow("")
    /** Short, non-sensitive reason for [Status.ERROR] (e.g. "port in use"). */
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private val lock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var pool: ThreadPoolExecutor? = null
    @Volatile private var startedAtMillis: Long = 0L
    @Volatile private var appContext: Context? = null

    // ── prefs ────────────────────────────────────────────────────────────────

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretPrefs(context: Context): SharedPreferences =
        EncryptedPrefsFactory.safeCreate(context.applicationContext, SECRET_PREFS)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).commit()
    }

    /** Single-segment folder name under the app's shared bucket. */
    fun rootName(context: Context): String =
        McpWorkspace.rootName(prefs(context).getString(KEY_ROOT_NAME, McpWorkspace.DEFAULT_ROOT_NAME))

    /** Only a plain single segment is accepted; anything else falls back. */
    fun setRootName(context: Context, raw: String) {
        prefs(context).edit().putString(KEY_ROOT_NAME, McpWorkspace.rootName(raw)).commit()
    }

    /**
     * The one directory this server may read: `<filesDir>/minis-global/shared/<name>`.
     * App-private (zero permissions, unaffected by scoped storage on Android 10+)
     * and at the same time the host side of `/var/minis/shared` in the PRoot
     * guest, so the user can manage files there from Minis' own Shared Folders
     * screen / file browser.
     */
    fun rootDir(context: Context): File =
        File(File(context.applicationContext.filesDir, "minis-global/shared"), rootName(context))

    /** `http://127.0.0.1:18790/mcp` — the URL to paste into an MCP client. */
    fun endpointUrl(): String = "http://$HOST:$PORT$ENDPOINT_PATH"

    /** Current bearer token, minting one on first use. Never log the result. */
    fun token(context: Context): String {
        val store = secretPrefs(context)
        val existing = store.getString(KEY_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = newToken()
        store.edit().putString(KEY_TOKEN, fresh).commit()
        return fresh
    }

    /** Rotates the token; restarts the listener if it was running. */
    fun regenerateToken(context: Context): String {
        val running = isRunning()
        if (running) stopInternal()
        val fresh = newToken()
        secretPrefs(context).edit().putString(KEY_TOKEN, fresh).commit()
        if (running) startInternal(context)
        return fresh
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Masked form for the UI: never enough to reuse. */
    fun maskedToken(context: Context): String {
        val t = secretPrefs(context).getString(KEY_TOKEN, null)
        if (t.isNullOrBlank()) return "—"
        return if (t.length <= 8) "•".repeat(t.length) else "•".repeat(16) + t.takeLast(4)
    }

    // ── lifecycle ────────────────────────────────────────────────────────────

    fun isRunning(): Boolean = serverSocket?.isClosed == false

    /** Called once from MinisApp after subsystems are ready. No-op when off. */
    fun autoStart(context: Context) {
        appContext = context.applicationContext
        if (!enabled(context)) {
            _status.value = Status.OFF
            return
        }
        runCatching { startInternal(context) }
            .onFailure { Log.w(TAG, "local MCP server autoStart failed: ${it.javaClass.simpleName}") }
    }

    /** User flipped the switch on. Returns true when the listener is up. */
    fun enable(context: Context): Boolean {
        setEnabled(context, true)
        return runCatching { startInternal(context) }.getOrDefault(false)
    }

    /** User flipped the switch off: stop listening immediately. */
    fun disable(context: Context) {
        setEnabled(context, false)
        stopInternal()
    }

    fun stopInternal() {
        synchronized(lock) {
            val ss = serverSocket
            serverSocket = null
            runCatching { ss?.close() }
            acceptThread?.interrupt()
            acceptThread = null
            pool?.shutdownNow()
            pool = null
            startedAtMillis = 0L
        }
        _status.value = Status.OFF
        _lastError.value = ""
    }

    private fun startInternal(context: Context): Boolean {
        synchronized(lock) {
            if (isRunning()) return true
            val ctx = context.applicationContext
            appContext = ctx
            val root = rootDir(ctx)
            runCatching { root.mkdirs() }
            // Mint the token before binding so a client can never hit a
            // listener whose expected token is still blank.
            runCatching { token(ctx) }.onFailure {
                _lastError.value = "token unavailable"
                _status.value = Status.ERROR
                Log.w(TAG, "local MCP server not started: token store unavailable")
                return false
            }
            if (!root.isDirectory) {
                _lastError.value = "workspace folder unavailable"
                _status.value = Status.ERROR
                Log.w(TAG, "local MCP server not started: workspace folder unavailable")
                return false
            }
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName(HOST), PORT), 8)
                }
            } catch (t: Throwable) {
                // Only the exception class is logged — never request data.
                _lastError.value = when (t) {
                    is java.net.BindException -> "port $PORT is already in use"
                    is java.net.SocketException -> "loopback bind not permitted"
                    else -> "bind failed (${t.javaClass.simpleName})"
                }
                _status.value = Status.ERROR
                Log.w(TAG, "local MCP server bind failed: ${t.javaClass.simpleName}")
                return false
            }
            serverSocket = socket
            startedAtMillis = System.currentTimeMillis()
            pool = ThreadPoolExecutor(
                MAX_CONCURRENT,
                MAX_CONCURRENT,
                10L,
                TimeUnit.SECONDS,
                SynchronousQueue(),
                daemonFactory("doro-mcp-http"),
            )
            val thread = Thread({ acceptLoop(socket) }, "doro-mcp-accept").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
            acceptThread = thread
            _lastError.value = ""
            _status.value = Status.RUNNING
            thread.start()
            Log.i(TAG, "local MCP server listening on $HOST:$PORT (read-only, bearer required)")
            return true
        }
    }

    private fun daemonFactory(prefix: String): ThreadFactory {
        val counter = AtomicInteger(0)
        return ThreadFactory { r ->
            Thread(r, "$prefix-${counter.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client: Socket = try {
                socket.accept()
            } catch (t: Throwable) {
                if (socket.isClosed) return
                Log.w(TAG, "accept loop stopped: ${t.javaClass.simpleName}")
                if (_status.value == Status.RUNNING) {
                    _status.value = Status.ERROR
                    _lastError.value = "listener stopped"
                }
                return
            }
            val executor = pool
            if (executor == null) {
                runCatching { client.close() }
                continue
            }
            try {
                executor.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                // Too many in flight: answer 503 and drop the connection.
                runCatching {
                    client.soTimeout = 1_000
                    writeReply(client.getOutputStream(), McpHttp.Reply(503, "{\"error\":\"busy\"}"))
                }
                runCatching { client.close() }
            }
        }
    }

    // ── one request ──────────────────────────────────────────────────────────

    private data class Request(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private class BadRequest(val status: Int, override val message: String) : Exception(message)

    private fun serve(client: Socket) {
        try {
            client.soTimeout = REQUEST_TIMEOUT_MS
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()
            val request = try {
                readRequest(input)
            } catch (bad: BadRequest) {
                writeReply(output, McpHttp.Reply(bad.status, "{\"error\":\"${bad.message}\"}"))
                return
            } catch (_: Throwable) {
                return
            }
            val ctx = appContext
            val secret = ctx?.let { runCatching { token(it) }.getOrNull() }.orEmpty()
            val root = ctx?.let { rootDir(it) } ?: File("/nonexistent")
            val reply = McpHttp.handle(
                method = request.method,
                target = request.target,
                headers = request.headers,
                body = request.body,
                expectedToken = secret,
                root = root,
                startedAtMillis = startedAtMillis,
                now = { System.currentTimeMillis() },
            )
            writeReply(output, reply)
        } catch (_: Throwable) {
            // Swallow: a dropped client is not an error worth logging with data.
        } finally {
            runCatching { client.close() }
        }
    }

    private fun readRequest(input: InputStream): Request {
        val headerBytes = ByteArrayOutputStream()
        var prev1 = -1
        var prev2 = -1
        var prev3 = -1
        while (true) {
            val b = input.read()
            if (b < 0) throw BadRequest(400, "incomplete request")
            headerBytes.write(b)
            if (headerBytes.size() > McpHttp.MAX_HEADER_BYTES) throw BadRequest(431, "headers too large")
            if (b == '\n'.code) {
                // End of the header block: "\n\n" or "\r\n\r\n".
                if (prev1 == '\n'.code) break
                if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code) break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        val head = String(headerBytes.toByteArray(), StandardCharsets.ISO_8859_1)
        val lines = head.split("\n").map { it.trimEnd('\r') }
        if (lines.isEmpty() || lines[0].isEmpty()) throw BadRequest(400, "malformed request")
        val startLine = lines[0].split(" ")
        if (startLine.size < 2) throw BadRequest(400, "malformed request line")
        val method = startLine[0]
        val target = startLine[1]
        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            if (headers.size >= McpHttp.MAX_HEADER_COUNT) throw BadRequest(431, "too many headers")
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (headers.containsKey(name)) {
                // Duplicate Content-Length / Transfer-Encoding is a smuggling shape.
                if (name == "content-length" || name == "transfer-encoding") throw BadRequest(400, "duplicate header")
                continue
            }
            headers[name] = value
        }
        val te = headers["transfer-encoding"]
        val body: ByteArray = if (te != null && te.contains("chunked", ignoreCase = true)) {
            readChunked(input)
        } else {
            val rawLen = headers["content-length"]
            val length = rawLen?.toIntOrNull() ?: 0
            if (length < 0) throw BadRequest(400, "bad content-length")
            if (length > McpHttp.MAX_BODY_BYTES) throw BadRequest(413, "request body too large")
            if (length == 0) ByteArray(0) else readExactly(input, length)
        }
        return Request(method, target, headers, body)
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(out, read, length - read)
            if (n < 0) throw BadRequest(400, "truncated body")
            read += n
        }
        return out
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input, MAX_CHUNK_LINE)
            val sizeToken = sizeLine.substringBefore(';').trim()
            val size = sizeToken.toIntOrNull(16) ?: throw BadRequest(400, "bad chunk size")
            if (size < 0) throw BadRequest(400, "bad chunk size")
            if (size == 0) {
                // Consume trailers until the blank line (bounded).
                repeat(16) {
                    val trailer = readLine(input, MAX_CHUNK_LINE)
                    if (trailer.isEmpty()) return out.toByteArray()
                }
                return out.toByteArray()
            }
            if (out.size() + size > McpHttp.MAX_BODY_BYTES) throw BadRequest(413, "request body too large")
            out.write(readExactly(input, size))
            // Trailing CRLF after the chunk payload.
            readLine(input, 4)
        }
    }

    private fun readLine(input: InputStream, max: Int): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) throw BadRequest(400, "incomplete request")
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > max) throw BadRequest(400, "line too long")
        }
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    private fun writeReply(output: OutputStream, reply: McpHttp.Reply) {
        val bodyBytes = reply.body.toByteArray(StandardCharsets.UTF_8)
        val head = StringBuilder()
            .append("HTTP/1.1 ").append(reply.status).append(' ').append(reasonPhrase(reply.status)).append("\r\n")
            .append("Content-Type: ").append(reply.contentType).append("\r\n")
            .append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n")
        reply.allow?.let { head.append("Allow: ").append(it).append("\r\n") }
        head.append("\r\n")
        output.write(head.toString().toByteArray(StandardCharsets.ISO_8859_1))
        if (bodyBytes.isNotEmpty()) output.write(bodyBytes)
        output.flush()
    }
}
