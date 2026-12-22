package com.openminis.app.provider.freelane

import android.content.Context
import com.openminis.app.BuildConfig
import com.openminis.app.network.NetworkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * [Ultra fusion] Read-only catalogue of two third-party free model lanes
 * (OpenCode Zen / Kilo). Offline seeds are local source facts, NOT a promise
 * that models are currently available or callable. No provider is created,
 * no default group is changed and no chat/probe request is ever sent.
 * The only network call is the explicit per-lane GET /models after confirm.
 */
object FreeLaneDirectory {
    enum class Lane(val id: String, val label: String, val base: String,
                    val fixedAuth: String?, val seeds: List<String>) {
        ZEN("zen", "OpenCode Zen", "https://opencode.ai/zen/v1", "Bearer public",
            listOf("deepseek-v4.1-flash-free", "big-pickle")),
        KILO("kilo", "Kilo", "https://api.kilo.ai/api/gateway", null,
            listOf("kilo-auto/free", "nvidia/nemotron-3.5-lightning:free"));
        val modelsUrl: String get() = "$base/models"
        companion object { fun fromId(id: String): Lane? = entries.firstOrNull { it.id == id } }
    }

    data class ModelRow(val id: String, val freeEvidence: String)
    data class LaneState(
        val lane: Lane,
        val models: List<ModelRow>,
        val source: String,          // "seed" | "cache" | "live"
        val status: String,          // "never" | "ok" | "limited" | "refused" | "error" | "cancelled"
        val lastCheckMs: Long,
        val stale: Boolean,
    )

    private const val FILE = "free_lane_directory_v1.json"
    private const val MAX_BODY = 2 * 1024 * 1024

    private fun prefsFile(context: Context) = File(context.filesDir, FILE)

    private fun readCache(context: Context): Map<String, LaneState> {
        val out = HashMap<String, LaneState>()
        val f = prefsFile(context)
        if (!f.isFile) return out
        val obj = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return out
        if (obj.optInt("version", 0) != 1) return out
        val arr = obj.optJSONArray("lanes") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lane = Lane.fromId(o.optString("id")) ?: continue
            val models = ArrayList<ModelRow>()
            val marr = o.optJSONArray("models") ?: JSONArray()
            for (j in 0 until marr.length()) {
                val m = marr.optJSONObject(j) ?: continue
                val id = m.optString("id")
                if (id.isNotBlank()) models.add(ModelRow(id, m.optString("evidence", "live")))
            }
            out[lane.id] = LaneState(lane, models, "cache", o.optString("status", "never"),
                o.optLong("lastCheckMs", 0L), stale = true)
        }
        return out
    }

    /** Pure local load: never touches the network. */
    fun loadLocal(context: Context): List<LaneState> {
        val cached = readCache(context)
        return Lane.entries.map { lane ->
            cached[lane.id] ?: LaneState(lane,
                lane.seeds.map { ModelRow(it, "seed") }, "seed", "never", 0L, stale = true)
        }
    }

    private fun writeObservation(context: Context, state: LaneState) {
        val obj = JSONObject().put("version", 1)
        val arr = JSONArray()
        for (s in loadLocal(context)) {
            val cur = if (s.lane == state.lane) state else s
            val marr = JSONArray()
            for (m in cur.models) marr.put(JSONObject().put("id", m.id).put("evidence", m.freeEvidence))
            arr.put(JSONObject().put("id", cur.lane.id).put("models", marr)
                .put("status", cur.status).put("lastCheckMs", cur.lastCheckMs))
        }
        obj.put("lanes", arr)
        runCatching {
            val tmp = File(prefsFile(context).parentFile, "$FILE.tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(prefsFile(context))) { tmp.delete(); throw java.io.IOException("rename failed") }
        }
    }

    fun clearLocal(context: Context, lane: Lane) {
        val f = prefsFile(context)
        if (!f.isFile) return
        val obj = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return
        val kept = JSONArray()
        val arr = obj.optJSONArray("lanes") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != lane.id) kept.put(o)
        }
        obj.put("lanes", kept)
        runCatching { f.writeText(obj.toString()) }
    }

    /** Explicit user-confirmed refresh for one lane. One bounded GET /models. */
    suspend fun refresh(context: Context, lane: Lane): LaneState = withContext(Dispatchers.IO) {
        val base = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
        val client = NetworkHttp.client(NetworkHttp.DEFAULT_TAG, base)
        val req = Request.Builder().url(lane.modelsUrl).get()
            .header("User-Agent", "DoroMinis/${BuildConfig.VERSION_NAME} (Android ${android.os.Build.VERSION.RELEASE})")
            .apply { if (lane.fixedAuth != null) header("Authorization", lane.fixedAuth) }
            .build()
        val now = System.currentTimeMillis()
        try {
            client.newCall(req).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) {
                    val status = when (code) { 429 -> "limited"; 401, 403 -> "refused"; else -> "error" }
                    val old = loadLocal(context).first { it.lane == lane }
                    return@withContext old.copy(status = status, lastCheckMs = now).also { writeObservation(context, it) }
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank() || raw.length > MAX_BODY) {
                    val old = loadLocal(context).first { it.lane == lane }
                    return@withContext old.copy(status = "error", lastCheckMs = now)
                }
                val models = parse(lane, raw) ?: run {
                    val old = loadLocal(context).first { it.lane == lane }
                    return@withContext old.copy(status = "error", lastCheckMs = now)
                }
                LaneState(lane, models, "live", "ok", now, stale = false)
                    .also { writeObservation(context, it) }
            }
        } catch (e: java.io.IOException) {
            loadLocal(context).first { it.lane == lane }.copy(status = "error", lastCheckMs = now)
        }
    }

    /** Parse OpenAI-compatible /models JSON and keep only free-evidence rows. */
    fun parse(lane: Lane, raw: String): List<ModelRow>? {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val data = root.optJSONArray("data") ?: return null
        val rows = ArrayList<ModelRow>()
        for (i in 0 until data.length().coerceAtMost(5000)) {
            val o = data.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            if (id.isEmpty() || id.length > 256) continue
            when (lane) {
                Lane.ZEN -> if (id.equals("big-pickle", true) || id.endsWith("-free", true))
                    rows.add(ModelRow(id, "candidate"))
                Lane.KILO -> if (o.has("isFree") && o.opt("isFree") == true)
                    rows.add(ModelRow(id, "isFree"))
            }
        }
        return rows
    }
}
