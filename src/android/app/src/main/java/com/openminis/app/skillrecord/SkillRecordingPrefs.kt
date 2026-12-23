package com.openminis.app.skillrecord

import android.content.Context

/**
 * [Doro fusion / Ultra skill recording] Local SharedPreferences store for the
 * recording / replay policy. One JSON string under one key; no Room table, no
 * database version change, no script or recording is stored.
 *
 * Defaults to [SkillRecordingPolicy.Policy] (OFF, empty allowlist, 40 steps,
 * 5s timeout). A corrupt or unknown-version record is dropped on read.
 */
object SkillRecordingPrefs {

    private const val PREFS = "skill_recording_policy"
    private const val KEY_POLICY = "policy_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): SkillRecordingPolicy.Policy {
        val raw = runCatching { prefs(context).getString(KEY_POLICY, null) }.getOrNull()
        val decoded = runCatching { SkillRecordingPolicy.decode(raw) }.getOrNull()
        return decoded ?: SkillRecordingPolicy.Policy()
    }

    /** Returns true only when the record was persisted synchronously. */
    fun save(context: Context, policy: SkillRecordingPolicy.Policy): Boolean =
        runCatching {
            prefs(context).edit()
                .putString(KEY_POLICY, SkillRecordingPolicy.encode(policy))
                .commit()
        }.getOrDefault(false)
}
