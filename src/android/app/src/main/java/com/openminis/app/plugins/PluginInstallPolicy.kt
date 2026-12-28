package com.openminis.app.plugins

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra plugin market — install step]
 * Local plugin-manifest import. Pure JVM (no Android APIs) so it can be
 * unit-tested; storage lives in [PluginInstallStore].
 *
 * What "installing" means here: a manifest the USER pastes is validated and
 * recorded as an installed, metadata-only entry (name, version, author,
 * transport, declared permissions). Nothing is downloaded, no code is run,
 * no server is started, no permission is granted — the record is a note the
 * user keeps, and uninstalling just removes it. Execution is deliberately out
 * of scope: a plugin that drives tools must still go through MCP settings or
 * the agent's own tool switches.
 *
 * The parser is fail-closed: unknown schema versions, missing required fields,
 * oversized text, a bad id or an unknown transport all reject the manifest.
 */
object PluginInstallPolicy {

    const val SCHEMA = 1
    const val MAX_INSTALLED = 30
    const val MAX_ID = 64
    const val MAX_NAME = 60
    const val MAX_VERSION = 24
    const val MAX_AUTHOR = 60
    const val MAX_DESCRIPTION = 300
    const val MAX_ENTRY = 200
    const val MAX_PERMISSIONS = 12
    const val MAX_PERMISSION = 40
    const val MAX_MANIFEST_CHARS = 16 * 1024

    /** Transport names a manifest may declare. */
    val TRANSPORTS = setOf("mcp-stdio", "mcp-http", "http", "none")

    data class Installed(
        val id: String,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val transport: String,
        val entry: String,
        val permissions: List<String>,
        val requiresNetwork: Boolean,
        val installedAt: Long,
    )

    /** Why a manifest was rejected; the UI maps each to a string. */
    enum class Reject { EMPTY, TOO_LARGE, NOT_JSON, SCHEMA, ID, NAME, VERSION, AUTHOR, DESCRIPTION, TRANSPORT, ENTRY, PERMISSIONS, FULL }

    data class Result(val installed: Installed?, val reject: Reject?)

    private val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")
    private val PERM_RE = Regex("^[a-z][a-z0-9._:-]{1,39}$")

    /** Parses + validates one pasted manifest. Exactly one of the fields is set. */
    fun parse(raw: String, now: Long = 0L): Result {
        val text = raw.trim()
        if (text.isEmpty()) return Result(null, Reject.EMPTY)
        if (text.length > MAX_MANIFEST_CHARS) return Result(null, Reject.TOO_LARGE)
        val root = try {
            JSONObject(text)
        } catch (_: Throwable) {
            return Result(null, Reject.NOT_JSON)
        }
        if (root.optInt("schema", SCHEMA) != SCHEMA) return Result(null, Reject.SCHEMA)

        val id = root.optString("id", "").trim()
        if (!ID_RE.matches(id) || id.length > MAX_ID) return Result(null, Reject.ID)

        val name = root.optString("name", "").trim()
        if (name.isEmpty() || name.length > MAX_NAME) return Result(null, Reject.NAME)

        val version = root.optString("version", "").trim()
        if (version.isEmpty() || version.length > MAX_VERSION) return Result(null, Reject.VERSION)

        val author = root.optString("author", "").trim()
        if (author.length > MAX_AUTHOR) return Result(null, Reject.AUTHOR)

        val description = root.optString("description", "").trim()
        if (description.length > MAX_DESCRIPTION) return Result(null, Reject.DESCRIPTION)

        val transport = root.optString("transport", "none").trim().lowercase().ifEmpty { "none" }
        if (transport !in TRANSPORTS) return Result(null, Reject.TRANSPORT)

        val entry = root.optString("entry", "").trim()
        if (entry.length > MAX_ENTRY) return Result(null, Reject.ENTRY)

        val perms = parsePermissions(root.optJSONArray("permissions"))
            ?: return Result(null, Reject.PERMISSIONS)

        return Result(
            Installed(
                id = id,
                name = name,
                version = version,
                author = author,
                description = description,
                transport = transport,
                entry = entry,
                permissions = perms,
                requiresNetwork = root.optBoolean("requiresNetwork", false),
                installedAt = now,
            ),
            null,
        )
    }

    private fun parsePermissions(arr: JSONArray?): List<String>? {
        if (arr == null) return emptyList()
        if (arr.length() > MAX_PERMISSIONS) return null
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optString(i, "").trim().lowercase()
            if (!PERM_RE.matches(p)) return null
            if (p !in out) out.add(p)
        }
        return out
    }

    /**
     * Installs [item]: a manifest with the same id replaces the older record
     * (version upgrade) and moves to the top; a new id is only accepted while
     * there is room ([MAX_INSTALLED]).
     */
    fun install(list: List<Installed>, item: Installed): List<Installed>? {
        val isUpgrade = list.any { it.id == item.id }
        if (!isUpgrade && list.size >= MAX_INSTALLED) return null
        val next = list.filter { it.id != item.id }.toMutableList()
        next.add(0, item)
        return next.take(MAX_INSTALLED)
    }

    fun uninstall(list: List<Installed>, id: String): List<Installed> = list.filter { it.id != id }

    /** Version string of the installed record, or null when not installed. */
    fun installedVersion(list: List<Installed>, id: String): String? = list.firstOrNull { it.id == id }?.version

    fun encode(list: List<Installed>): String {
        val arr = JSONArray()
        for (it in list) {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("version", it.version)
                    .put("author", it.author)
                    .put("description", it.description)
                    .put("transport", it.transport)
                    .put("entry", it.entry)
                    .put("permissions", JSONArray(it.permissions))
                    .put("requiresNetwork", it.requiresNetwork)
                    .put("installedAt", it.installedAt),
            )
        }
        return JSONObject().put("v", SCHEMA).put("items", arr).toString()
    }

    /** Fail-closed decode: wrong version or unparsable → empty. */
    fun decode(raw: String?): List<Installed> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONObject(raw)
            if (root.optInt("v", -1) != SCHEMA) return emptyList()
            val arr = root.optJSONArray("items") ?: return emptyList()
            val out = ArrayList<Installed>(arr.length())
            for (i in 0 until arr.length()) {
                if (out.size >= MAX_INSTALLED) break
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val name = o.optString("name", "")
                val version = o.optString("version", "")
                if (!ID_RE.matches(id) || name.isEmpty() || version.isEmpty()) continue
                val perms = parsePermissions(o.optJSONArray("permissions")) ?: continue
                out.add(
                    Installed(
                        id = id,
                        name = name,
                        version = version,
                        author = o.optString("author", ""),
                        description = o.optString("description", ""),
                        transport = o.optString("transport", "none").ifEmpty { "none" },
                        entry = o.optString("entry", ""),
                        permissions = perms,
                        requiresNetwork = o.optBoolean("requiresNetwork", false),
                        installedAt = o.optLong("installedAt", 0L),
                    ),
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
