package com.openminis.app.routine

import android.content.Context

/**
 * [Doro fusion / Routines] Local SharedPreferences store
 * (`doro_routine_prefs`, one JSON string). No Room, no schema change.
 */
object RoutineStore {

    private const val PREFS = "doro_routine_prefs"
    private const val KEY = "routines_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<RoutinePolicy.Routine> {
        val raw = runCatching { prefs(context).getString(KEY, null) }.getOrNull()
        return runCatching { RoutinePolicy.decode(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, list: List<RoutinePolicy.Routine>): Boolean = runCatching {
        prefs(context).edit().putString(KEY, RoutinePolicy.encode(list)).commit()
    }.getOrDefault(false)

    fun add(context: Context, name: String, prompt: String): Boolean {
        val next = RoutinePolicy.add(load(context), name, prompt) ?: return false
        return save(context, next)
    }

    fun remove(context: Context, id: String): Boolean = save(context, RoutinePolicy.remove(load(context), id))
}
