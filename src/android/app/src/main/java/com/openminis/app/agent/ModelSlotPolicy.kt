package com.openminis.app.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra multi-agent model slots] Pure JVM policy for the
 * "model slot" list: an ordered set of model-group ids that sub agents without
 * a pinned group rotate through, one slot per running child job.
 *
 * Nothing here reads settings or picks a model on its own: the caller passes
 * the stored slot list and the number of sub agents already running, and gets
 * back the group id for the new child (or null = behave as before). An empty
 * list means "no slots": every sub agent keeps its own pin / model tier.
 */
object ModelSlotPolicy {

    /** One slot per concurrent child job at most (mirrors MultiAgentPolicy). */
    const val MAX_SLOTS = MultiAgentPolicy.MAX_CHILD_JOBS

    private const val MAX_ID = 128

    /**
     * JSON round-trip for the stored list. Kept as plain JSON text so one
     * SharedPreferences string holds it (no Room migration).
     */
    fun encode(slots: List<String>): String = JSONObject().put("v", 1).put("slots", JSONArray(slots)).toString()

    /** Fail-closed decode: unparsable or newer version → empty list. */
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONObject(raw)
            if (root.optInt("v", -1) != 1) return emptyList()
            val arr = root.optJSONArray("slots") ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isEmpty() || id.length > MAX_ID) continue
                if (id !in out) out.add(id)
                if (out.size >= MAX_SLOTS) break
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * The group id a new child job should run on, given the slots and how many
     * children are already running. Round-robin over the slot list; null when
     * there are no slots (caller falls back to the normal resolution).
     */
    fun slotFor(slots: List<String>, running: Int): String? {
        if (slots.isEmpty()) return null
        val idx = ((running % slots.size) + slots.size) % slots.size
        return slots[idx]
    }

    /** Removes one slot by position; out-of-range is a no-op. */
    fun removeAt(slots: List<String>, index: Int): List<String> =
        if (index !in slots.indices) slots else slots.filterIndexed { i, _ -> i != index }

    /** Drops ids that no longer resolve to a group (called after a group is deleted). */
    fun retainKnown(slots: List<String>, knownGroupIds: Set<String>): List<String> =
        slots.filter { it in knownGroupIds }
}
