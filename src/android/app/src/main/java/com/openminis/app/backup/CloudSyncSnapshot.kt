package com.openminis.app.backup

import android.content.Context
import org.json.JSONObject

/**
 * [Doro fusion] Cloud-sync snapshot (default off; explicit taps only).
 *
 * By user decision it carries ONLY: a whitelist of app settings (prefs keys
 * under appearance/composer/translation-settings files, never model entry
 * ids, never any secret) and the count of sessions. Chat message bodies,
 * provider credentials and keys are NEVER included.
 */
object CloudSyncSnapshot {
    private const val FORMAT = "dorominis-cloud-sync"
    private const val VERSION = 1

    /** Prefs file → whitelist of keys that may be synced. */
    private val whitelist: Map<String, List<String>> = mapOf(
        "appearance_prefs" to listOf("theme_mode", "font_size", "show_round"),
        "composer_input_prefs" to listOf("enter_to_send"),
        "translate_settings" to listOf("lang", "message_button_enabled", "enabled"),
    )

    fun build(context: Context): String {
        val settings = JSONObject()
        for ((file, keys) in whitelist) {
            val p = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
            val o = JSONObject()
            for (k in keys) {
                @Suppress("UNCHECKED_CAST")
                val v: Any? = p.all[k]
                if (v is Boolean || v is String || v is Int || v is Long) o.put(k, v)
            }
            if (o.length() > 0) settings.put(file, o)
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("settings", settings)
            .toString(2)
    }

    /** Apply whitelisted keys from a snapshot; returns how many keys were applied. */
    fun apply(context: Context, json: String): Pair<Int, String?> {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return 0 to "不是有效的 JSON"
        if (root.optString("format") != FORMAT) return 0 to "不是本应用的同步快照"
        val settings = root.optJSONObject("settings") ?: return 0 to "快照里没有设置"
        var applied = 0
        for ((file, keys) in whitelist) {
            val o = settings.optJSONObject(file) ?: continue
            val p = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
            val e = p.edit()
            for (k in keys) {
                if (!o.has(k)) continue
                val v = o.opt(k)
                when (v) {
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is String -> e.putString(k, v)
                    else -> continue
                }
                applied++
            }
            e.apply()
        }
        return applied to null
    }
}
