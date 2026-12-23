package com.openminis.app.mcp.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra MCP resources and prompts] Pure JVM policy for the
 * LOCAL, READ-ONLY metadata catalog attached to an MCP server entry.
 *
 * Scope (deliberate):
 *  - This is NOT an MCP client. It never connects to a server, never speaks
 *    JSON-RPC over HTTP/STDIO, never refreshes automatically and never sends
 *    a resource or prompt anywhere. It only parses and validates a catalogue
 *    snapshot the user pasted (e.g. the `resources/list` and `prompts/list`
 *    results copied from `minis-mcp-cli`), caps it, and hands it to
 *    [McpCatalogStore] for a local file round trip.
 *  - Display-only metadata: uri / name / description / mimeType for resources;
 *    name / description / argument names for prompts. No resource contents,
 *    no prompt bodies, no secrets.
 *
 * Accepted input shapes (both are plain metadata objects):
 *   1. {"resources":[…],"prompts":[…]}
 *   2. {"result":{"resources":[…],"prompts":[…]}}   (pasted JSON-RPC result)
 * A resource needs a non-blank "uri"; a prompt needs a non-blank "name".
 * Entries that fail validation are dropped (counted in [ParseResult]), the
 * valid ones are kept. Bad overall input returns an [Error] and no catalog.
 */
object McpCatalogPolicy {

    const val FORMAT_VERSION = 1
    const val MAX_INPUT_CHARS = 200_000
    const val MAX_SERVERS = 40
    const val MAX_RESOURCES = 100
    const val MAX_PROMPTS = 100
    const val MAX_SERVER_ID_CHARS = 96
    const val MAX_URI_CHARS = 512
    const val MAX_NAME_CHARS = 200
    const val MAX_DESCRIPTION_CHARS = 300
    const val MAX_MIME_CHARS = 100
    const val MAX_ARGUMENT_CHARS = 100
    const val MAX_ARGUMENTS_PER_PROMPT = 20

    private const val MAX_STORED_CHARS = 512_000

    data class ResourceEntry(
        val uri: String,
        val name: String = "",
        val description: String = "",
        val mimeType: String = "",
    )

    data class PromptEntry(
        val name: String,
        val description: String = "",
        val arguments: List<String> = emptyList(),
    )

    data class Catalog(
        val serverId: String,
        val resources: List<ResourceEntry> = emptyList(),
        val prompts: List<PromptEntry> = emptyList(),
        val savedAt: Long = 0L,
    ) {
        val isEmpty: Boolean get() = resources.isEmpty() && prompts.isEmpty()
    }

    enum class Error { EMPTY, BAD_SERVER_ID, TOO_LARGE, BAD_JSON, NO_ENTRIES }

    data class ParseResult(
        val catalog: Catalog? = null,
        val error: Error? = null,
        val droppedResources: Int = 0,
        val droppedPrompts: Int = 0,
    ) {
        val ok: Boolean get() = catalog != null
    }

    /** Trim and bound a server id; null when unusable as a catalog key. */
    fun sanitizeServerId(raw: String?): String? {
        val id = raw?.trim().orEmpty()
        if (id.isEmpty() || id.length > MAX_SERVER_ID_CHARS) return null
        return id
    }

    /**
     * Parse a pasted catalogue snapshot for [serverId]. [now] is the savedAt
     * stamp the caller wants recorded (kept as a parameter so this stays a
     * pure function for tests).
     */
    fun parseSnapshot(serverId: String, text: String?, now: Long = 0L): ParseResult {
        val id = sanitizeServerId(serverId) ?: return ParseResult(error = Error.BAD_SERVER_ID)
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return ParseResult(error = Error.EMPTY)
        if (raw.length > MAX_INPUT_CHARS) return ParseResult(error = Error.TOO_LARGE)
        val root = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return ParseResult(error = Error.BAD_JSON)
        }
        // Shape 2: a pasted JSON-RPC result wrapper.
        val container = root.optJSONObject("result") ?: root
        val resourcesArray = container.optJSONArray("resources")
        val promptsArray = container.optJSONArray("prompts")
        if (resourcesArray == null && promptsArray == null) {
            return ParseResult(error = Error.NO_ENTRIES)
        }
        val resources = parseResources(resourcesArray)
        val prompts = parsePrompts(promptsArray)
        val catalog = Catalog(
            serverId = id,
            resources = resources.entries,
            prompts = prompts.entries,
            savedAt = now,
        )
        if (catalog.isEmpty) {
            return ParseResult(error = Error.NO_ENTRIES, droppedResources = resources.dropped, droppedPrompts = prompts.dropped)
        }
        return ParseResult(catalog = catalog, droppedResources = resources.dropped, droppedPrompts = prompts.dropped)
    }

    private data class Batch<T>(val entries: List<T>, val dropped: Int)

    private fun parseResources(array: JSONArray?): Batch<ResourceEntry> {
        if (array == null) return Batch(emptyList(), 0)
        val out = ArrayList<ResourceEntry>()
        val seen = HashSet<String>()
        var dropped = 0
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            if (obj == null) { dropped++; continue }
            val uri = clip(obj.optString("uri", ""), MAX_URI_CHARS)
            if (uri.isEmpty()) { dropped++; continue }
            if (!seen.add(uri)) { dropped++; continue }
            if (out.size >= MAX_RESOURCES) { dropped++; continue }
            out.add(
                ResourceEntry(
                    uri = uri,
                    name = clip(obj.optString("name", ""), MAX_NAME_CHARS),
                    description = clip(obj.optString("description", ""), MAX_DESCRIPTION_CHARS),
                    mimeType = clip(obj.optString("mimeType", ""), MAX_MIME_CHARS),
                ),
            )
        }
        return Batch(out, dropped)
    }

    private fun parsePrompts(array: JSONArray?): Batch<PromptEntry> {
        if (array == null) return Batch(emptyList(), 0)
        val out = ArrayList<PromptEntry>()
        val seen = HashSet<String>()
        var dropped = 0
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            if (obj == null) { dropped++; continue }
            val name = clip(obj.optString("name", ""), MAX_NAME_CHARS)
            if (name.isEmpty()) { dropped++; continue }
            if (!seen.add(name)) { dropped++; continue }
            if (out.size >= MAX_PROMPTS) { dropped++; continue }
            val args = ArrayList<String>()
            val argsArray = obj.optJSONArray("arguments")
            if (argsArray != null) {
                for (j in 0 until argsArray.length()) {
                    val arg = argumentsOf(argsArray, j)
                    if (arg == null) continue
                    if (args.size >= MAX_ARGUMENTS_PER_PROMPT) break
                    if (arg !in args) args.add(arg)
                }
            }
            out.add(
                PromptEntry(
                    name = name,
                    description = clip(obj.optString("description", ""), MAX_DESCRIPTION_CHARS),
                    arguments = args,
                ),
            )
        }
        return Batch(out, dropped)
    }

    /** An argument may be a bare string or an MCP {name: …} object. */
    private fun argumentsOf(array: JSONArray, index: Int): String? {
        val direct = array.optString(index, "").trim()
        if (direct.isNotEmpty() && array.optJSONObject(index) == null) return clip(direct, MAX_ARGUMENT_CHARS)
        val obj = array.optJSONObject(index) ?: return null
        val name = clip(obj.optString("name", ""), MAX_ARGUMENT_CHARS)
        return name.ifEmpty { null }
    }

    private fun clip(raw: String, max: Int): String {
        val t = raw.trim()
        if (t.length <= max) return t
        return t.substring(0, max)
    }

    // ─── Whole-file codec (catalog.json) ────────────────────────────────────

    /** {"v":1,"catalogs":{"<serverId>":{"resources":[…],"prompts":[…],"savedAt":…}}} */
    fun encodeAll(catalogs: Map<String, Catalog>): String {
        val root = JSONObject().put("v", FORMAT_VERSION)
        val map = JSONObject()
        for ((id, catalog) in catalogs) {
            val key = sanitizeServerId(id) ?: continue
            if (catalog.isEmpty) continue
            map.put(key, encodeCatalog(catalog))
        }
        root.put("catalogs", map)
        return root.toString()
    }

    private fun encodeCatalog(catalog: Catalog): JSONObject {
        val out = JSONObject()
        val resources = JSONArray()
        for (r in catalog.resources) {
            resources.put(
                JSONObject()
                    .put("uri", r.uri)
                    .put("name", r.name)
                    .put("description", r.description)
                    .put("mimeType", r.mimeType),
            )
        }
        val prompts = JSONArray()
        for (p in catalog.prompts) {
            val args = JSONArray()
            for (a in p.arguments) args.put(a)
            prompts.put(
                JSONObject()
                    .put("name", p.name)
                    .put("description", p.description)
                    .put("arguments", args),
            )
        }
        out.put("resources", resources)
        out.put("prompts", prompts)
        out.put("savedAt", catalog.savedAt)
        return out
    }

    /**
     * Decode the whole catalog file. A wrong version, bad JSON or a corrupt
     * top-level shape returns an empty map; an individual bad server entry is
     * skipped while the others survive. Never throws.
     */
    fun decodeAll(raw: String?): Map<String, Catalog> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_STORED_CHARS) return emptyMap()
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return emptyMap()
        }
        if (root.optInt("v", -1) != FORMAT_VERSION) return emptyMap()
        val map = root.optJSONObject("catalogs") ?: return emptyMap()
        val out = LinkedHashMap<String, Catalog>()
        for (key in map.keys()) {
            if (out.size >= MAX_SERVERS) break
            val id = sanitizeServerId(key) ?: continue
            val obj = map.optJSONObject(key) ?: continue
            val catalog = decodeCatalog(id, obj) ?: continue
            out[id] = catalog
        }
        return out
    }

    private fun decodeCatalog(id: String, obj: JSONObject): Catalog? {
        val resources = parseResources(obj.optJSONArray("resources")).entries
        val prompts = parsePrompts(obj.optJSONArray("prompts")).entries
        val catalog = Catalog(
            serverId = id,
            resources = resources,
            prompts = prompts,
            savedAt = obj.optLong("savedAt", 0L).coerceAtLeast(0L),
        )
        return catalog.takeUnless { it.isEmpty }
    }
}
