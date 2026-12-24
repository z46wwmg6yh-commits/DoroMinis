package com.openminis.app.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * [Doro fusion] One-shot, user-triggered MCP `tools/list` over streamable HTTP
 * (JSON-RPC 2.0). Sends only the tools/list request; shows the returned tool
 * names. No auto-refresh, no tool invocation, no local server state kept.
 */
object McpHttpProbe {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun toolsList(url: String, headers: Map<String, String>): String = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/list")
                .put("params", JSONObject())
                .toString()
            val rb = Request.Builder().url(url)
                .post(body.toRequestBody("application/json".toMediaType()))
            for ((k, v) in headers) runCatching { rb.header(k, v) }
            val resp = client.newCall(rb.build()).execute()
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return@withContext "HTTP ${resp.code}: " + text.take(120)
            val arr = JSONObject(text).optJSONObject("result")?.optJSONArray("tools")
            if (arr == null) return@withContext "响应中没有 tools 列表：" + text.take(120)
            val names = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
            if (names.isEmpty()) "tools/list 返回 0 个工具" else "工具：" + names.joinToString(", ").take(600)
        } catch (e: Exception) {
            "失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }
}
