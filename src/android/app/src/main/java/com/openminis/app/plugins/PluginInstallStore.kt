package com.openminis.app.plugins

import android.content.Context

/**
 * [Doro fusion / Ultra plugin market — install step] Local SharedPreferences
 * store for manifests the user imported (`doro_plugin_install_prefs`).
 * Metadata only: nothing is downloaded or executed.
 */
object PluginInstallStore {

    private const val PREFS = "doro_plugin_install_prefs"
    private const val KEY = "installed_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<PluginInstallPolicy.Installed> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull()
        return runCatching { PluginInstallPolicy.decode(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, list: List<PluginInstallPolicy.Installed>): Boolean = runCatching {
        prefs(context).edit().putString(KEY, PluginInstallPolicy.encode(list)).commit()
    }.getOrDefault(false)

    /** Parses [raw] and, when valid, records it. Null result fields = stored. */
    fun importManifest(
        context: Context,
        raw: String,
        now: Long = System.currentTimeMillis(),
    ): PluginInstallPolicy.Result {
        val parsed = PluginInstallPolicy.parse(raw, now)
        val item = parsed.installed ?: return parsed
        val next = PluginInstallPolicy.install(load(context), item)
            ?: return PluginInstallPolicy.Result(null, PluginInstallPolicy.Reject.FULL)
        save(context, next)
        return parsed
    }

    fun uninstall(context: Context, id: String): Boolean =
        save(context, PluginInstallPolicy.uninstall(load(context), id))
}
