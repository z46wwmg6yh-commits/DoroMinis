package io.github.nanomuse.hub

import android.content.Context
import android.os.Build
import com.openminis.app.BuildConfig
import com.openminis.app.logging.AppLogger
import com.openminis.app.util.EncryptedPrefsFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * [P4/hub] DoroMinis's port of nanoMuse's device hub client.
 *
 * Scope of this first slice (deliberately small & safe):
 *   - one outbound WebSocket to a hub relay; the phone registers with `hello`
 *   - inbound actions: `info`, `task`, `task.status`, `stop`
 *   - every other action (shell / files / screen / open / notify / approve) is
 *     REFUSED by [HubActions] — the approval gate (`guard`) is not ported yet
 *   - OFF by default. The relay endpoint + token are configured by hand in
 *     Settings → Device hub (token is kept in EncryptedSharedPreferences).
 */
object Hub {
    const val VERSION = BuildConfig.VERSION_NAME
    const val DEFAULT_ENDPOINT = "https://cloud.nanomuse.cn"

    private const val PREFS = "doro_hub"
    private const val SECRET_PREFS = "doro_hub_secret"
    private const val KEY_ENABLED = "hub.enabled"
    private const val KEY_DEVICE_ID = "hub.device_id"
    private const val KEY_NAME = "hub.name"
    private const val KEY_ENDPOINT = "hub.endpoint"
    private const val KEY_REMOTE_CONTROL = "hub.remote_control"
    private const val KEY_TOKEN = "hub.token"

    /** Only the actions this build really implements; refused ones are not advertised. */
    val ACTIONS = listOf("info", "task", "task.status", "stop")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretPrefs(context: Context) =
        EncryptedPrefsFactory.safeCreate(context.applicationContext, SECRET_PREFS)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) autoStart(context) else stop(context)
    }

    fun remoteControl(context: Context): Boolean = prefs(context).getBoolean(KEY_REMOTE_CONTROL, false)

    fun setRemoteControl(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_REMOTE_CONTROL, on).apply()
    }

    fun endpoint(context: Context): String =
        prefs(context).getString(KEY_ENDPOINT, null)?.trim()?.takeIf { it.isNotBlank() } ?: DEFAULT_ENDPOINT

    fun setEndpoint(context: Context, value: String) {
        prefs(context).edit().putString(KEY_ENDPOINT, value.trim().take(200)).apply()
    }

    fun token(context: Context): String? {
        secretPrefs(context).getString(KEY_TOKEN, null)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        // Debug builds only: an adb/automation helper can drop files/hub_token_import
        // (one line, already-sanitised token) to avoid IME corruption while typing
        // a 43-char secret. It is consumed immediately and deleted.
        if (BuildConfig.DEBUG) {
            val f = java.io.File(context.applicationContext.filesDir, "hub_token_import")
            if (f.isFile) {
                val v = runCatching { sanitizeToken(f.readText()) }.getOrNull().orEmpty()
                runCatching { f.delete() }
                if (v.isNotBlank()) {
                    secretPrefs(context).edit().putString(KEY_TOKEN, v).apply()
                    return v
                }
            }
        }
        return null
    }

    /** Token alphabet from the relay is [A-Za-z0-9._-]; IMEs may turn ASCII '-' into
     *  full-width look-alikes, so normalise those back and drop anything else. */
    private fun sanitizeToken(value: String): String {
        // NFKC folds full-width letters/digits/underscore/hyphen that CJK IMEs
        // produce back to ASCII; keep only the relay's token alphabet.
        val normalized = runCatching {
            java.text.Normalizer.normalize(value.trim(), java.text.Normalizer.Form.NFKC)
        }.getOrDefault(value.trim())
        val folded = normalized.map { raw ->
            when (raw) {
                '\u2014', '\u2013', '\u2212' -> '-'
                else -> raw
            }
        }.joinToString("")
        return buildString {
            for (c in folded) {
                if ((c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-' || c == '.') append(c)
            }
        }
    }

    fun setToken(context: Context, value: String) {
        val v = sanitizeToken(value)
        if (v.isEmpty()) secretPrefs(context).edit().remove(KEY_TOKEN).apply()
        else secretPrefs(context).edit().putString(KEY_TOKEN, v).apply()
    }

    fun deviceId(context: Context): String {
        val p = prefs(context)
        p.getString(KEY_DEVICE_ID, null)?.let { return it }
        val id = "phone-" + UUID.randomUUID().toString().replace("-", "").take(12)
        p.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    fun name(context: Context): String =
        prefs(context).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: defaultName()

    fun setName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_NAME, name.trim().take(60)).apply()
        client?.rename(name(context))
    }

    fun defaultName(): String {
        val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().trim()
        val raw = if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
        return raw.trim().ifBlank { "Phone" }.take(60)
    }

    fun hubUrl(context: Context): String {
        val base = endpoint(context).trimEnd('/')
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            base.startsWith("wss://") || base.startsWith("ws://") -> base
            else -> base
        } + "/v1/hub"
    }

    // ── the connection ─────────────────────────────────────────────────────

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()
    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail.asStateFlow()

    @Volatile private var client: HubClient? = null
    @Volatile private var appContext: Context? = null

    @Synchronized
    fun autoStart(context: Context) {
        if (!enabled(context)) return
        if (token(context).isNullOrBlank()) return
        start(context)
    }

    @Synchronized
    fun start(context: Context) {
        if (client != null) return
        val app = context.applicationContext
        val key = token(app) ?: return
        val url = hubUrl(app)
        appContext = app
        val c = HubClient(
            url = url,
            key = key,
            hello = { hello(app) },
            onCall = { call -> HubActions.handle(app, call) },
            onDevices = { list -> _devices.value = list },
            onState = { on, detail -> _connected.value = on; _detail.value = detail },
        )
        client = c
        try {
            c.start()
        } catch (t: Throwable) {
            // A malformed token or URL must never crash the settings screen.
            runCatching { c.stop() }
            client = null
            _connected.value = false
            _detail.value = "connect failed: ${t.message?.take(80)}"
            AppLogger.warning(TAG, "hub start failed: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        HubService.start(app)
        AppLogger.info(TAG, "joining the hub at $url as ${deviceId(app)}")
    }

    @Synchronized
    fun stop(context: Context) {
        client?.stop()
        client = null
        _connected.value = false
        _devices.value = emptyList()
        _detail.value = ""
        HubService.stop(context.applicationContext)
    }

    fun restart(context: Context) {
        stop(context)
        autoStart(context)
    }

    private fun hello(context: Context): JSONObject = JSONObject()
        .put("type", "hello")
        .put(
            "device",
            JSONObject()
                .put("id", deviceId(context))
                .put("name", name(context))
                .put("kind", "phone")
                .put("os", "Android ${Build.VERSION.RELEASE}")
                .put("version", VERSION)
                .put("actions", JSONArray(ACTIONS)),
        )

    // ── calls out ──────────────────────────────────────────────────────────

    val isConnected: Boolean get() = client?.connected == true

    @Throws(HubException::class)
    fun call(to: String, action: String, args: JSONObject = JSONObject(), timeoutMs: Long = 120_000L, onEvent: ((JSONObject) -> Unit)? = null): JSONObject {
        val c = client ?: throw HubException("disconnected", "this phone is not on the hub")
        return c.call(to, action, args, timeoutMs, onEvent)
    }

    fun callWithId(id: String, to: String, action: String, args: JSONObject, timeoutMs: Long, onEvent: ((JSONObject) -> Unit)? = null): JSONObject {
        val c = client ?: throw HubException("disconnected", "the hub is not connected")
        return c.callWithId(id, to, action, args, timeoutMs, onEvent)
    }

    fun forget(deviceId: String) = client?.forget(deviceId)

    /** The other devices of the account — never this phone, never a browser tab. */
    fun others(context: Context): List<Device> {
        val me = deviceId(context)
        return _devices.value.filter { it.id != me && it.kind != "web" }
    }

    fun find(context: Context, query: String?): Device? {
        val all = others(context)
        val q = query?.trim()?.lowercase().orEmpty()
        if (q.isEmpty()) return all.filter { it.online }.singleOrNull()
        all.firstOrNull { it.name.lowercase() == q || it.id == query }?.let { return it }
        all.filter { it.name.lowercase().contains(q) }.singleOrNull()?.let { return it }
        val kind = when (q) {
            "pc", "computer", "desktop", "电脑", "mac", "windows" -> "computer"
            "phone", "手机" -> "phone"
            else -> null
        }
        return kind?.let { k -> all.filter { it.online && it.kind == k }.singleOrNull() }
    }

    private const val TAG = "Hub"
}
