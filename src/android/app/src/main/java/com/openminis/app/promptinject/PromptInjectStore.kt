package com.openminis.app.promptinject

import android.content.Context

/**
 * [Doro fusion] Extra system-prompt text, either global or scoped to one
 * provider instance. Local SharedPreferences only; never leaves the device
 * except as part of the normal system prompt sent to the model the user chose.
 *
 * Resolution order for a session: provider-instance override (if non-blank)
 * → global extra (if non-blank) → nothing. Length capped so a pasted blob can
 * never blow up the prompt.
 */
object PromptInjectStore {
    private const val PREFS = "prompt_inject_prefs"
    private const val K_GLOBAL = "global_text"
    private const val K_INST = "instance_text_json"
    const val MAX_CHARS = 2000

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun global(context: Context): String =
        prefs(context).getString(K_GLOBAL, "").orEmpty()

    fun setGlobal(context: Context, text: String) {
        val v = text.trim().take(MAX_CHARS)
        if (v.isEmpty()) prefs(context).edit().remove(K_GLOBAL).apply()
        else prefs(context).edit().putString(K_GLOBAL, v).apply()
    }

    private fun loadMap(context: Context): Map<String, String> = runCatching {
        val raw = prefs(context).getString(K_INST, null) ?: return emptyMap()
        val o = org.json.JSONObject(raw)
        val out = HashMap<String, String>()
        o.keys().forEach { k ->
            val v = o.optString(k, "").trim()
            if (v.isNotEmpty()) out[k] = v
        }
        out
    }.getOrDefault(emptyMap())

    fun instanceOverride(context: Context, instanceId: String?): String =
        if (instanceId.isNullOrBlank()) "" else loadMap(context)[instanceId].orEmpty()

    fun setInstanceOverride(context: Context, instanceId: String, text: String) {
        if (instanceId.isBlank()) return
        val map = loadMap(context).toMutableMap()
        val v = text.trim().take(MAX_CHARS)
        if (v.isEmpty()) map.remove(instanceId) else map[instanceId] = v
        val o = org.json.JSONObject()
        map.forEach { (k, value) -> o.put(k, value) }
        prefs(context).edit().putString(K_INST, o.toString()).apply()
    }

    /** The fragment to append to the system prompt, or null when nothing is set. */
    fun resolve(context: Context, instanceId: String?): String? {
        val scoped = instanceOverride(context, instanceId)
        if (scoped.isNotBlank()) return "# Extra instructions (provider)\n" + scoped
        val g = global(context)
        if (g.isNotBlank()) return "# Extra instructions\n" + g
        return null
    }
}
