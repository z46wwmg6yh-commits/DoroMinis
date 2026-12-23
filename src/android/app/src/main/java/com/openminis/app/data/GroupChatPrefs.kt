package com.openminis.app.data

import android.content.Context
import com.openminis.app.agent.GroupChatPolicy

/**
 * [Doro fusion / Ultra AI group chat] Local SharedPreferences store for the
 * group chat settings. One JSON string under one key; no Room table, no
 * database version change.
 *
 * Defaults to [GroupChatPolicy.Config] (disabled, no members, sequential,
 * 2 rounds, seed 1). A corrupt or unknown-version record is dropped on read
 * and the default is returned. Saving only writes the settings record: it
 * does not create a session, call a model or send anything.
 */
object GroupChatPrefs {

    private const val PREFS = "ai_group_chat_prefs"
    private const val KEY_CONFIG = "config_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): GroupChatPolicy.Config {
        val raw = runCatching { prefs(context).getString(KEY_CONFIG, null) }.getOrNull()
        val decoded = runCatching { GroupChatPolicy.decode(raw) }.getOrNull()
        return decoded ?: GroupChatPolicy.Config()
    }

    /** Returns true only when the record was persisted synchronously. */
    fun save(context: Context, config: GroupChatPolicy.Config): Boolean =
        runCatching {
            prefs(context).edit()
                .putString(KEY_CONFIG, GroupChatPolicy.encode(config))
                .commit()
        }.getOrDefault(false)
}
