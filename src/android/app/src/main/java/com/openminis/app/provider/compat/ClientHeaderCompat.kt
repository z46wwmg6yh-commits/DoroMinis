package com.openminis.app.provider.compat

import android.content.Context
import android.content.SharedPreferences
import com.openminis.app.BuildConfig

/**
 * [Ultra/Rikka fusion] Global, opt-in User-Agent compatibility profile for
 * normal API-key model requests. Only writes User-Agent; never touches auth,
 * URL, body, streaming or OAuth paths (those pass defaultUserAgent = null).
 * Default OFF so existing per-provider UA behaviour is byte-for-byte unchanged.
 */
object ClientHeaderCompat {
    private const val PREFS = "client_header_compat_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_CUSTOM = "custom_ua"
    private const val MAX_UA = 256

    enum class Mode(val id: String) { OFF("off"), DORO("doro"), CUSTOM("custom");

        companion object {
            fun fromId(raw: String?): Mode = entries.firstOrNull { it.id == raw } ?: OFF
        }
    }

    @Volatile private var cachedMode: Mode = Mode.OFF
    @Volatile private var cachedCustom: String = ""

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun prime(context: Context) {
        val p = prefs(context)
        cachedMode = Mode.fromId(p.getString(KEY_MODE, Mode.OFF.id))
        cachedCustom = p.getString(KEY_CUSTOM, "").orEmpty()
    }

    fun mode(context: Context): Mode = Mode.fromId(prefs(context).getString(KEY_MODE, Mode.OFF.id))
    fun customUserAgent(context: Context): String = prefs(context).getString(KEY_CUSTOM, "").orEmpty()

    fun setMode(context: Context, mode: Mode) {
        prefs(context).edit().putString(KEY_MODE, mode.id).apply()
        cachedMode = mode
    }

    /** Returns null when the text is not a valid single-line HTTP header value. */
    fun validateUserAgent(value: String): String? {
        val v = value.trim()
        if (v.isEmpty() || v.length > MAX_UA) return null
        if (v.any { it.code < 0x20 || it.code == 0x7f || it.code > 0x7e }) return null
        return v
    }

    fun setCustomUserAgent(context: Context, raw: String): Boolean {
        if (raw.isBlank()) {
            prefs(context).edit().remove(KEY_CUSTOM).apply()
            cachedCustom = ""
            return true
        }
        val v = validateUserAgent(raw) ?: return false
        prefs(context).edit().putString(KEY_CUSTOM, v).apply()
        cachedCustom = v
        return true
    }

    private fun doroMinimal(): String {
        val release = runCatching { android.os.Build.VERSION.RELEASE }.getOrNull() ?: "Android"
        return "DoroMinis/${BuildConfig.VERSION_NAME} (Android $release)"
    }

    /** Cached global UA override; null means "no global override, use default". */
    fun globalUserAgent(): String? = when (cachedMode) {
        Mode.OFF -> null
        Mode.DORO -> doroMinimal()
        Mode.CUSTOM -> cachedCustom.takeIf { it.isNotBlank() }
    }
}
