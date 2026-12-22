package com.openminis.app.data

import android.content.Context

/** [Fusion] User-facing runtime limits. Defaults preserve existing behaviour. */
object RuntimeLimitsPrefs {
    private const val PREFS = "runtime_limits_prefs"
    private const val KEY_SESSION = "max_concurrent_sessions"
    private const val KEY_CHILD = "max_child_jobs_per_parent"
    const val DEFAULT_SESSION = 6
    const val DEFAULT_CHILD = 3

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun maxSessions(context: Context): Int =
        prefs(context).getInt(KEY_SESSION, DEFAULT_SESSION).coerceIn(1, 16)

    fun maxChildJobs(context: Context): Int =
        prefs(context).getInt(KEY_CHILD, DEFAULT_CHILD).coerceIn(1, 6)

    fun setMaxSessions(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_SESSION, value.coerceIn(1, 16)).apply()
    }

    fun setMaxChildJobs(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_CHILD, value.coerceIn(1, 6)).apply()
    }

    /** Apply persisted limits to the in-memory managers (called once at app start). */
    fun apply(context: Context) {
        com.openminis.app.service.SessionConcurrencyManager.setUserMaxConcurrent(maxSessions(context))
        com.openminis.app.agent.jobs.AgentJobRegistry.setUserMaxConcurrentChildJobs(maxChildJobs(context))
    }
}
