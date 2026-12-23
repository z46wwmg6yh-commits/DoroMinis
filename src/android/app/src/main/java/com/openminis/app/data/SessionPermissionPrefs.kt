package com.openminis.app.data

import android.content.Context
import com.openminis.app.security.SessionPermissionMode

/**
 * [Doro fusion / Ultra] Persisted session permission tier.
 *
 * One SharedPreferences file, one string key, no Room table and no database
 * version bump. A missing key (every existing install) means
 * [SessionPermissionMode.DEFAULT] = STANDARD, which is the host behaviour with
 * no extra gate, so upgrading changes nothing until the user picks a tier.
 */
object SessionPermissionPrefs {
    private const val PREFS = "session_permission_prefs"
    private const val KEY_MODE = "mode_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): SessionPermissionMode = SessionPermissionMode.parse(
        runCatching { prefs(context).getString(KEY_MODE, null) }.getOrNull(),
    )

    fun setMode(context: Context, mode: SessionPermissionMode) {
        runCatching { prefs(context).edit().putString(KEY_MODE, mode.wire).apply() }
    }
}
