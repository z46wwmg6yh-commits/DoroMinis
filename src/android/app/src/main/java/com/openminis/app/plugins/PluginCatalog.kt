package com.openminis.app.plugins

import android.content.Context
import org.json.JSONObject

/**
 * [Doro fusion / Ultra plugin market] OFFLINE, READ-ONLY catalog loader.
 *
 * Reads the bundled asset `plugin_catalog.json` and hands back display entries
 * that already passed [PluginCatalogPolicy]. There is no registry HTTP call, no
 * download, no install, no command execution and no MCP client registration in
 * this file — the catalog is a reference list the user can read.
 *
 * Any parse failure returns an empty list rather than half-populated entries.
 */
object PluginCatalog {

    const val ASSET: String = "plugin_catalog.json"

    data class Entry(
        val id: String,
        val name: String,
        val category: String,
        val transport: String,
        val summary: String,
        val requiresNetwork: Boolean,
    )

    fun load(context: Context): List<Entry> {
        val raw = try {
            context.applicationContext.assets.open(ASSET).bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            return emptyList()
        }
        return parse(raw)
    }

    /** Pure parse of the bundled JSON text; invalid or unknown entries skipped. */
    fun parse(raw: String): List<Entry> {
        val root = try {
            JSONObject(raw)
        } catch (t: Throwable) {
            return emptyList()
        }
        val source = root.optString("source", "")
        val array = root.optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<Entry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "")
            val name = obj.optString("name", "")
            val category = obj.optString("category", "")
            val transport = obj.optString("transport", "")
            if (!PluginCatalogPolicy.isDisplayable(id, name, category, transport, source)) continue
            out.add(
                Entry(
                    id = id,
                    name = name,
                    category = category,
                    transport = transport,
                    summary = obj.optString("summary", ""),
                    requiresNetwork = obj.optBoolean("requiresNetwork", false),
                ),
            )
        }
        return out
    }
}
