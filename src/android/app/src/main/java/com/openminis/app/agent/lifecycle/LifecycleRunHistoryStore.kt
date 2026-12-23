package com.openminis.app.agent.lifecycle

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Rikka lifecycle hooks] Local persistence for the read-only
 * list of EXPLICIT manual hook runs: ONE SharedPreferences string in this app
 * private storage, separate from `lifecycle_hooks_prefs` so no existing key
 * (command text, enabled, authorized) is touched.
 *
 * Boundaries:
 *  - written ONLY by [save], which the settings page calls right after the
 *    user pressed its "run now" button; automatic fires from
 *    [LifecycleHooks.fire] are not recorded here and still store nothing;
 *  - only the event wire name, a timestamp and the bounded status head line
 *    are stored: no command text, no script output body, no environment, no
 *    working directory;
 *  - a record that cannot be decoded is dropped on load instead of being
 *    repaired into something the user did not produce.
 */
object LifecycleRunHistoryStore {

    private const val PREFS = "lifecycle_hook_history_prefs"
    private const val KEY_RUNS = "runs_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Never throws: a missing or corrupt value yields an empty list. */
    fun load(context: Context): List<LifecycleRunHistoryPolicy.Run> =
        decode(runCatching { prefs(context).getString(KEY_RUNS, null) }.getOrNull())

    /** Append one manual-run line (newest first, bounded) and persist. */
    fun save(
        context: Context,
        run: LifecycleRunHistoryPolicy.Run,
    ): List<LifecycleRunHistoryPolicy.Run> {
        val next = LifecycleRunHistoryPolicy.append(load(context), run)
        runCatching { prefs(context).edit().putString(KEY_RUNS, encode(next)).apply() }
        return next
    }

    fun clear(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_RUNS).apply() }
    }

    // ── JSON (tolerant on read, strict on write) ───────────────────────────

    internal fun encode(runs: List<LifecycleRunHistoryPolicy.Run>): String {
        val arr = JSONArray()
        for (r in runs) {
            arr.put(
                JSONObject()
                    .put("event", r.eventWire)
                    .put("at", r.atMs)
                    .put("outcome", r.outcome),
            )
        }
        return JSONObject()
            .put("v", LifecycleRunHistoryPolicy.FORMAT_VERSION)
            .put("runs", arr)
            .toString()
    }

    internal fun decode(raw: String?): List<LifecycleRunHistoryPolicy.Run> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (root.optInt("v", 0) != LifecycleRunHistoryPolicy.FORMAT_VERSION) return emptyList()
        val arr = root.optJSONArray("runs") ?: return emptyList()
        val out = ArrayList<LifecycleRunHistoryPolicy.Run>(
            arr.length().coerceAtMost(LifecycleRunHistoryPolicy.MAX_RECORDS),
        )
        for (i in 0 until arr.length()) {
            if (out.size >= LifecycleRunHistoryPolicy.MAX_RECORDS) break
            val o = arr.optJSONObject(i) ?: continue
            val run = LifecycleRunHistoryPolicy.Run(
                eventWire = o.optString("event", ""),
                atMs = o.optLong("at", 0L),
                outcome = o.optString("outcome", ""),
            )
            val safe = LifecycleRunHistoryPolicy.sanitize(run) ?: continue
            out.add(safe)
        }
        return out
    }
}
