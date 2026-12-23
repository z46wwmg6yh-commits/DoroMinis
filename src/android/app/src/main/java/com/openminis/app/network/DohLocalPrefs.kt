package com.openminis.app.network

import android.content.Context

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice only] Single-key
 * SharedPreferences store (`minis_doh_local_prefs` / `doh.local.v1`) for the
 * local DoH preference note and the last explicit probe results.
 *
 * A separate prefs file on purpose: the existing `minis_network`
 * NetworkSettings blob and NetworkHub are not read or written here, so no
 * route, DNS path or toggle can change through this store. Nothing here
 * starts a request; [DohProbe] only runs from an explicit button tap.
 */
object DohLocalPrefs {

    private const val PREFS = "minis_doh_local_prefs"
    const val KEY = "doh.local.v1"

    /** Never throws: missing, corrupt or unreadable records read as the empty selection. */
    fun load(context: Context): DohLocalSelection {
        val raw = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null)
        }.getOrNull()
        return DohLocalCodec.decode(raw)
    }

    /** Synchronous commit; returns false when the write failed (state kept in memory by the caller). */
    fun save(context: Context, selection: DohLocalSelection): Boolean =
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, DohLocalCodec.encode(selection))
                .commit()
        }.getOrDefault(false)

    /** Choose a built-in preset (by id). Clears any custom URL. */
    fun selectPreset(context: Context, presetId: String): DohLocalSelection? {
        val preset = DohLocalPresets.byId(presetId) ?: return null
        val current = load(context)
        val next = current.copy(selectedPresetId = preset.id, customUrl = "")
        return next.takeIf { save(context, it) }
    }

    /** Choose a custom https template. Returns null when the URL is rejected or the write failed. */
    fun selectCustomUrl(context: Context, raw: String?): DohLocalSelection? {
        val normalized = DohLocalPresets.normalize(raw) ?: return null
        val current = load(context)
        val next = current.copy(selectedPresetId = null, customUrl = normalized)
        return next.takeIf { save(context, it) }
    }

    /** Record one explicit probe result for [url] (null ms = failed / timed out). */
    fun recordTest(context: Context, url: String, latencyMs: Long?, atMillis: Long): DohLocalSelection? {
        val normalized = DohLocalPresets.normalize(url) ?: return null
        val current = load(context)
        val tests = current.tests + (normalized to DohTestRecord(normalized, atMillis, latencyMs))
        val bounded = if (tests.size > DohLocalCodec.MAX_TESTS) {
            tests.entries
                .sortedByDescending { it.value.atMillis }
                .take(DohLocalCodec.MAX_TESTS)
                .associate { it.key to it.value }
        } else {
            tests
        }
        val next = current.copy(tests = bounded)
        return next.takeIf { save(context, it) }
    }

    /** Clear the stored preference note and probe results. */
    fun clear(context: Context): Boolean = save(context, DohLocalSelection())
}
