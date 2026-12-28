package com.openminis.app.checkpoint

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / codemode checkpoint + undo ledger] Pure policy for pre-write
 * file checkpoints: every time a file tool is about to overwrite a file that
 * already exists, the old bytes are kept as a snapshot that can be restored.
 *
 * Pure JVM (org.json only); the filesystem lives in CheckpointStore.
 *  - only files up to [MAX_BYTES_PER] are snapshotted;
 *  - at most [MAX_SNAPSHOTS] kept, oldest dropped first;
 *  - ids are `cp_<time36>_<pathhash36>` and are the snapshot file name stem.
 */
object CheckpointPolicy {

    const val FORMAT_VERSION = 1
    const val MAX_SNAPSHOTS = 30
    const val MAX_BYTES_PER = 2 * 1024 * 1024

    data class Snapshot(val id: String, val path: String, val hostPath: String, val size: Int, val at: Long)

    private val idRe = Regex("^cp_[a-z0-9]{1,20}_[a-z0-9]{1,12}$")

    fun isValidId(id: String?): Boolean = id != null && idRe.matches(id)

    fun hashPath(path: String): String = Integer.toHexString(path.hashCode()).take(12)

    fun newId(path: String, now: Long): String = "cp_" + now.toString(36) + "_" + hashPath(path)

    fun encode(list: List<Snapshot>): String {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject()
                    .put("id", s.id).put("path", s.path).put("host", s.hostPath)
                    .put("size", s.size).put("at", s.at),
            )
        }
        return JSONObject().put("v", FORMAT_VERSION).put("snapshots", arr).toString()
    }

    fun decode(raw: String?): List<Snapshot> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("snapshots") ?: return emptyList()
        val out = ArrayList<Snapshot>()
        for (i in 0 until arr.length()) {
            val so = arr.optJSONObject(i) ?: continue
            val id = so.optString("id")
            if (!isValidId(id)) continue
            out.add(
                Snapshot(
                    id = id,
                    path = so.optString("path"),
                    hostPath = so.optString("host"),
                    size = so.optInt("size", 0),
                    at = so.optLong("at", 0L),
                ),
            )
        }
        return out
    }

    /** Newest first, at most [MAX_SNAPSHOTS]. Returns the kept list and the ids to drop. */
    fun prune(all: List<Snapshot>): Pair<List<Snapshot>, List<String>> {
        val sorted = all.sortedByDescending { it.at }
        val keep = sorted.take(MAX_SNAPSHOTS)
        val drop = sorted.drop(MAX_SNAPSHOTS).map { it.id }
        return keep to drop
    }

    fun sizeLabel(bytes: Int): String = when {
        bytes >= 1024 * 1024 -> "${bytes / (1024 * 1024)}MB"
        bytes >= 1024 -> "${bytes / 1024}KB"
        else -> "${bytes}B"
    }
}
