package com.openminis.app.provider.freelane

import com.openminis.app.network.NetworkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * [Doro fusion] Explicit, user-tapped reachability probe for one free-model
 * lane: one bounded HTTPS GET to the lane's /models URL (same URL as the
 * existing refresh), returning the HTTP code and round-trip ms. No model is
 * called, no key is sent beyond the lane's fixed public token, nothing is
 * cached or stored, and nothing runs unless the button is tapped.
 */
object FreeLaneHealthProbe {
    data class Result(val ok: Boolean, val code: Int, val ms: Long, val detail: String)

    suspend fun probe(lane: FreeLaneDirectory.Lane): Result = withContext(Dispatchers.IO) {
        val base = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        val client = NetworkHttp.client(NetworkHttp.DEFAULT_TAG, base)
        val req = Request.Builder().url(lane.modelsUrl).head()
            .header("User-Agent", "DoroMinis health probe")
            .apply { if (lane.fixedAuth != null) header("Authorization", lane.fixedAuth) }
            .build()
        val start = System.currentTimeMillis()
        try {
            client.newCall(req).execute().use { resp ->
                val ms = System.currentTimeMillis() - start
                val code = resp.code
                val detail = when {
                    resp.isSuccessful -> "ok"
                    code == 429 -> "limited"
                    code == 401 || code == 403 -> "refused"
                    code == 405 -> "ok (HEAD not allowed, endpoint reachable)"
                    else -> "http $code"
                }
                Result(resp.isSuccessful || code == 405, code, ms, detail)
            }
        } catch (e: Exception) {
            val ms = System.currentTimeMillis() - start
            Result(false, 0, ms, e.message ?: e.javaClass.simpleName)
        }
    }
}
