package com.openminis.app.provider

import com.openminis.app.logging.AppLogger
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.OkHttpClient
import java.util.Collections

/** Request-local ownership. Never cancels a shared dispatcher or connection pool. */
class PrivateTranslationRequest {
    private val calls = Collections.synchronizedSet(mutableSetOf<Call>())
    @Volatile private var closed = false

    fun track(call: Call) {
        synchronized(calls) {
            if (closed) call.cancel() else calls.add(call)
        }
    }

    fun close() {
        val pending = synchronized(calls) {
            closed = true
            calls.toList().also { calls.clear() }
        }
        pending.forEach { it.cancel() }
    }

    /** Keep the routed client's transport, interceptors and timeouts; no payload diagnostics. */
    fun client(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .eventListenerFactory { call ->
            val original = base.eventListenerFactory.create(call)
            object : EventListener() {
                override fun callStart(call: Call) = track(call)
                // Preserve OpenAI's per-call upload watchdog and targeted eviction state.
                // These two callbacks only carry timing/connection metadata, not payloads.
                override fun connectionAcquired(call: Call, connection: Connection) {
                    original.connectionAcquired(call, connection)
                }
                override fun requestBodyEnd(call: Call, byteCount: Long) {
                    original.requestBodyEnd(call, byteCount)
                }
            }
        }.build()
}

/** Instance-scoped diagnostic gate, including raw SSE/error messages. No global settings change. */
class PrivateProviderLog(private val privateRequest: () -> Boolean) {
    val traceEnabled: Boolean get() = !privateRequest() && AppLogger.traceEnabled
    fun info(tag: String, message: String) { if (!privateRequest()) AppLogger.info(tag, message) }
    fun warning(tag: String, message: String) { if (!privateRequest()) AppLogger.warning(tag, message) }
    fun error(tag: String, message: String) { if (!privateRequest()) AppLogger.error(tag, message) }
    fun debug(tag: String, message: String) { if (!privateRequest()) AppLogger.debug(tag, message) }
    fun debug(tag: String, message: () -> String) { if (!privateRequest()) AppLogger.debug(tag, message) }
    fun trace(tag: String, message: () -> String) { if (!privateRequest()) AppLogger.trace(tag, message) }
    fun d(tag: String, message: String): Int = if (privateRequest()) 0 else android.util.Log.d(tag, message)
    fun i(tag: String, message: String): Int = if (privateRequest()) 0 else android.util.Log.i(tag, message)
    fun w(tag: String, message: String): Int = if (privateRequest()) 0 else android.util.Log.w(tag, message)
    fun e(tag: String, message: String): Int = if (privateRequest()) 0 else android.util.Log.e(tag, message)
}
