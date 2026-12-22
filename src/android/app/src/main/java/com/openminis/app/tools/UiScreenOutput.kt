package com.openminis.app.tools

import com.openminis.app.accessibility.ScreenPrivacy
import org.json.JSONArray
import org.json.JSONObject

/** A second output boundary: never fall back to an unparsed host dump/error. */
internal object UiScreenOutput {
    fun sanitize(raw: String): String? = runCatching {
        val obj = JSONObject(raw)
        require(obj.optBoolean("ok", false))
        scrub(obj)
        obj.toString()
    }.getOrNull()

    private fun scrub(value: Any?, inherited: Boolean = false) {
        when (value) {
            is JSONObject -> {
                val secret = inherited || ScreenPrivacy.isSensitive(
                    value.optBoolean("sensitive") || value.optBoolean("password") || value.optBoolean("isPassword"),
                    value.optString("resourceId"), value.optString("text"), value.optString("contentDesc"),
                    value.optString("description"), value.optString("hint"), value.optString("label"),
                )
                for (key in value.keys().asSequence().toList()) {
                    val child = value.opt(key)
                    if (secret && child is String && key in setOf(
                            "text", "contentDesc", "description", "hint", "label", "value", "resourceId",
                        )) value.put(key, ScreenPrivacy.REDACTED)
                    else scrub(child, secret)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) scrub(value.opt(i), inherited)
        }
    }
}
