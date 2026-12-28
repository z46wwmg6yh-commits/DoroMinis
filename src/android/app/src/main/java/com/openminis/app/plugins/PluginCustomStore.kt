package com.openminis.app.plugins

import android.content.Context
import java.util.UUID

/**
 * [Doro fusion / Ultra plugin market — dev kit slice] Local SharedPreferences
 * store for user-authored catalogue entries (`doro_plugin_custom_prefs`).
 */
object PluginCustomStore {

    private const val PREFS = "doro_plugin_custom_prefs"
    private const val KEY = "entries_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<PluginCustomPolicy.Entry> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull()
        return runCatching { PluginCustomPolicy.decode(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, list: List<PluginCustomPolicy.Entry>): Boolean = runCatching {
        prefs(context).edit().putString(KEY, PluginCustomPolicy.encode(list)).commit()
    }.getOrDefault(false)

    fun add(context: Context, draft: PluginCustomPolicy.Draft): Boolean {
        val id = "local_" + UUID.randomUUID().toString().take(8)
        val next = PluginCustomPolicy.add(load(context), draft, id, System.currentTimeMillis()) ?: return false
        return save(context, next)
    }

    fun remove(context: Context, id: String): Boolean = save(context, PluginCustomPolicy.remove(load(context), id))

    fun clear(context: Context): Boolean = save(context, emptyList())
}
