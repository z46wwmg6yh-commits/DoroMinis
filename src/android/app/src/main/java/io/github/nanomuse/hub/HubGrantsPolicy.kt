package io.github.nanomuse.hub

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / hub approval gate] Pure JVM policy for the local grant list:
 * which remote devices may send a `task` to this phone.
 *
 * The gate is fail-closed: a device is refused until the user approves it on
 * THIS phone (the approving side is always the human holding the phone).
 * Nothing here does I/O; [HubGrantsStore] persists the two lists.
 */
object HubGrantsPolicy {

    const val MAX_GRANTS = 20
    const val MAX_PENDING = 10
    const val MAX_ID = 80
    const val MAX_NAME = 40
    const val MAX_TEXT = 120
    private const val V = 1

    data class Grant(val id: String, val name: String, val grantedAt: Long)
    data class Pending(val id: String, val name: String, val text: String, val at: Long)

    private fun cleanId(raw: String?): String? {
        val id = raw?.trim().orEmpty()
        return id.takeIf { it.isNotEmpty() && it.length <= MAX_ID }
    }

    private fun cleanName(raw: String?): String =
        raw?.trim().orEmpty().take(MAX_NAME).ifEmpty { "?" }

    private fun cleanText(raw: String?): String =
        raw?.trim().orEmpty().replace(Regex("\\s+"), " ").take(MAX_TEXT)

    fun isGranted(grants: List<Grant>, id: String?): Boolean {
        val clean = cleanId(id) ?: return false
        return grants.any { it.id == clean }
    }

    /** Adds (or refreshes) a grant; keeps at most [MAX_GRANTS], newest first. */
    fun grant(grants: List<Grant>, id: String?, name: String?, now: Long): List<Grant> {
        val clean = cleanId(id) ?: return grants
        val next = grants.filter { it.id != clean }.toMutableList()
        next.add(0, Grant(clean, cleanName(name), now))
        return next.take(MAX_GRANTS)
    }

    fun revoke(grants: List<Grant>, id: String): List<Grant> = grants.filter { it.id != id }

    /** Records a refused task from an unapproved device (one row per device, newest text). */
    fun notePending(pending: List<Pending>, id: String?, name: String?, text: String?, now: Long): List<Pending> {
        val clean = cleanId(id) ?: return pending
        val next = pending.filter { it.id != clean }.toMutableList()
        next.add(0, Pending(clean, cleanName(name), cleanText(text), now))
        return next.take(MAX_PENDING)
    }

    fun dropPending(pending: List<Pending>, id: String): List<Pending> = pending.filter { it.id != id }

    fun encodeGrants(list: List<Grant>): String {
        val arr = JSONArray()
        for (g in list) arr.put(JSONObject().put("id", g.id).put("name", g.name).put("at", g.grantedAt))
        return JSONObject().put("v", V).put("grants", arr).toString()
    }

    fun decodeGrants(raw: String?): List<Grant> = decode(raw, "grants") { o ->
        val id = cleanId(o.optString("id")) ?: return@decode null
        Grant(id, cleanName(o.optString("name")), o.optLong("at", 0L))
    }

    fun encodePending(list: List<Pending>): String {
        val arr = JSONArray()
        for (p in list) arr.put(JSONObject().put("id", p.id).put("name", p.name).put("text", p.text).put("at", p.at))
        return JSONObject().put("v", V).put("pending", arr).toString()
    }

    fun decodePending(raw: String?): List<Pending> = decode(raw, "pending") { o ->
        val id = cleanId(o.optString("id")) ?: return@decode null
        Pending(id, cleanName(o.optString("name")), cleanText(o.optString("text")), o.optLong("at", 0L))
    }

    private fun <T> decode(raw: String?, key: String, item: (JSONObject) -> T?): List<T> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONObject(raw)
            if (root.optInt("v", -1) != V) return emptyList()
            val arr = root.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<T>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val v = item(o) ?: continue
                if (v !in out) out.add(v)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
