package com.openminis.app.network

import org.json.JSONObject

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice only] The persisted local
 * record: which preset (or custom https template) the user labelled as their
 * preference, plus the last EXPLICIT test result per endpoint.
 *
 * It is a preference note, not a resolver setting: nothing reads it to build
 * an HTTP client or a DNS request. The only network request in this slice is
 * [DohProbe], which runs when the user taps the test button.
 */
data class DohTestRecord(
    val url: String,
    val atMillis: Long,
    /** null = the last explicit probe failed or timed out. */
    val latencyMs: Long?,
)

data class DohLocalSelection(
    val selectedPresetId: String? = null,
    val customUrl: String = "",
    val tests: Map<String, DohTestRecord> = emptyMap(),
) {
    /** The endpoint the UI treats as chosen; null when nothing valid is stored. */
    val selectedUrl: String?
        get() = DohLocalPresets.byId(selectedPresetId)?.url ?: DohLocalPresets.normalize(customUrl)

    val isUnset: Boolean get() = selectedUrl == null
}

/** Pure JSON codec for [DohLocalSelection]; bad records decode to the empty default. */
object DohLocalCodec {

    const val FORMAT_VERSION = 1
    const val MAX_TESTS = 20

    fun encode(selection: DohLocalSelection): String {
        val root = JSONObject().put("v", FORMAT_VERSION)
        selection.selectedPresetId?.let { if (DohLocalPresets.byId(it) != null) root.put("selectedId", it) }
        val custom = DohLocalPresets.normalize(selection.customUrl)
        if (custom != null) root.put("customUrl", custom)
        val tests = JSONObject()
        var count = 0
        for ((url, record) in selection.tests) {
            if (count >= MAX_TESTS) break
            val normalized = DohLocalPresets.normalize(url) ?: continue
            val obj = JSONObject().put("at", record.atMillis)
            record.latencyMs?.let { obj.put("ms", it) }
            tests.put(normalized, obj)
            count++
        }
        root.put("tests", tests)
        return root.toString()
    }

    fun decode(raw: String?): DohLocalSelection {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return DohLocalSelection()
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return DohLocalSelection()
        }
        if (root.optInt("v", -1) != FORMAT_VERSION) return DohLocalSelection()
        val presetId = root.optString("selectedId", "").takeIf { DohLocalPresets.byId(it) != null }
        val custom = DohLocalPresets.normalize(root.optString("customUrl", "")).orEmpty()
        // A preset wins over a leftover custom URL; a stale id never survives.
        val cleanedCustom = if (presetId != null) "" else custom
        val tests = LinkedHashMap<String, DohTestRecord>()
        val testsObj = root.optJSONObject("tests")
        if (testsObj != null) {
            for (key in testsObj.keys()) {
                if (tests.size >= MAX_TESTS) break
                val url = DohLocalPresets.normalize(key) ?: continue
                val obj = testsObj.optJSONObject(key) ?: continue
                val at = obj.optLong("at", -1L)
                if (at < 0) continue
                val ms = if (obj.has("ms")) obj.optLong("ms", -1L).takeIf { it >= 0 } else null
                tests[url] = DohTestRecord(url = url, atMillis = at, latencyMs = ms)
            }
        }
        return DohLocalSelection(selectedPresetId = presetId, customUrl = cleanedCustom, tests = tests)
    }
}
