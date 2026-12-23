package com.openminis.app.mcp.catalog

import android.content.Context
import android.util.Log
import com.openminis.app.data.repository.MCPRepository
import java.io.File

/**
 * [Doro fusion / Ultra MCP resources and prompts] Local file store for the
 * read-only metadata catalog: `/…/files/minis-global/mcp-servers/catalog.json`
 * (the same host folder as the existing `servers.json`; that file is never
 * read or written here).
 *
 * No network, no DB, no schema version bump: the store is a single bounded
 * JSON file written atomically (tmp file + rename). A missing, unreadable or
 * corrupt file reads as an empty map; a failed write leaves the previous file
 * in place and returns false.
 */
class McpCatalogStore(private val context: Context) {

    companion object {
        private const val TAG = "McpCatalogStore"
        private const val DIR = "minis-global/mcp-servers"
        private const val FILE = "catalog.json"
    }

    private val file: File get() = File(File(context.filesDir, DIR), FILE)

    /** Read the stored catalogs, keyed by server id. Never throws. */
    fun load(): Map<String, McpCatalogPolicy.Catalog> {
        val f = file
        if (!f.isFile) return emptyMap()
        val text = try {
            f.readText()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read ${FILE}: ${e.javaClass.simpleName}")
            return emptyMap()
        }
        return McpCatalogPolicy.decodeAll(text)
    }

    /** Write the whole map. Returns true only when the file was replaced. */
    fun saveAll(catalogs: Map<String, McpCatalogPolicy.Catalog>): Boolean {
        val json = McpCatalogPolicy.encodeAll(catalogs)
        val target = file
        return try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$FILE.tmp")
            tmp.writeText(json)
            if (tmp.renameTo(target)) return true
            // renameTo can fail on some file systems; fall back to a direct write.
            target.writeText(json)
            tmp.delete()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not write ${FILE}: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Insert or replace one server's catalog; returns the new map or null on write failure. */
    fun put(catalog: McpCatalogPolicy.Catalog): Map<String, McpCatalogPolicy.Catalog>? {
        if (catalog.isEmpty) return null
        val current = load().toMutableMap()
        current[catalog.serverId] = catalog
        // Keep the most recently saved MAX_SERVERS entries only.
        val bounded = if (current.size > McpCatalogPolicy.MAX_SERVERS) {
            current.entries
                .sortedByDescending { it.value.savedAt }
                .take(McpCatalogPolicy.MAX_SERVERS)
                .associate { it.key to it.value }
        } else {
            current
        }
        return if (saveAll(bounded)) bounded else null
    }

    /** Remove one server's catalog; returns the new map or null on write failure. */
    fun remove(serverId: String): Map<String, McpCatalogPolicy.Catalog>? {
        val current = load().toMutableMap()
        if (!current.containsKey(serverId)) return current
        current.remove(serverId)
        return if (saveAll(current)) current else null
    }

    /** Drop catalogs whose server id is no longer configured in servers.json. */
    fun prune(keepIds: Set<String>): Map<String, McpCatalogPolicy.Catalog>? {
        val current = load()
        val kept = current.filterKeys { it in keepIds }
        if (kept.size == current.size) return current
        return if (saveAll(kept)) kept else null
    }

    /**
     * Convenience for callers that already hold an [MCPRepository]: the ids
     * currently configured. Read-only — never touches servers.json.
     */
    fun configuredIds(repo: MCPRepository): Set<String> = repo.servers.value.mapTo(HashSet()) { it.id }
}
