package com.openminis.app.plugins

/**
 * [Doro fusion / Ultra plugin market] PURE policy for the OFFLINE catalog.
 *
 * This build ships a bundled, read-only reference list of plugin/MCP presets.
 * The predicate here decides what may be shown and makes the boundary explicit
 * and testable:
 *  - an entry is display-only: [isInstallable] is always false for the offline
 *    source, so a future UI must not draw an install button for it;
 *  - only the known transports may be displayed;
 *  - a network-category entry must be labelled as network-using so the user is
 *    not surprised by a preset that leaves the device.
 *
 * No function in this file touches the network, the filesystem or a model.
 */
object PluginCatalogPolicy {

    const val SOURCE_BUNDLED_OFFLINE: String = "bundled-offline"

    val allowedTransports: Set<String> = setOf("stdio", "http", "sse")

    val allowedCategories: Set<String> = setOf("local", "network")

    /** Display-only: the offline catalog never installs or downloads anything. */
    fun isInstallable(source: String): Boolean = source != SOURCE_BUNDLED_OFFLINE

    /** An entry is displayable only when every field the UI renders is sane. */
    fun isDisplayable(
        id: String,
        name: String,
        category: String,
        transport: String,
        source: String,
    ): Boolean {
        if (id.isBlank() || name.isBlank()) return false
        if (id.length > 128 || name.length > 128) return false
        if (category !in allowedCategories) return false
        if (transport !in allowedTransports) return false
        return !isInstallable(source)
    }

    /** Network-category entries must carry the network flag; no silent traffic. */
    fun needsNetworkLabel(category: String, requiresNetwork: Boolean): Boolean =
        category == "network" || requiresNetwork

    /** Case-insensitive substring match over name + summary + category. */
    fun matchesQuery(name: String, summary: String, category: String, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return name.lowercase().contains(q) ||
            summary.lowercase().contains(q) ||
            category.lowercase().contains(q)
    }
}
