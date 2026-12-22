package com.openminis.app.tools

/** Pure preparation: never queries Android, foreground, permissions or a host. */
internal object UiActionArguments {
    enum class Error { INVALID, UNSUPPORTED, UNKNOWN }
    sealed class Plan {
        data class Command(val value: String) : Plan()
        data class Rejected(val error: Error) : Plan()
    }

    fun prepare(action: String, raw: (String) -> Any?, text: (String, String) -> String): Plan {
        fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
        fun coords(vararg keys: String): String? {
            val values = keys.map { UiCoordinates.parse(raw(it)) ?: return null }
            return values.joinToString(" ")
        }
        val invalid = Plan.Rejected(Error.INVALID)
        val command = when (action) {
            "tap" -> coords("x", "y")?.let { "android-a11y-cli tap xy $it" } ?: return invalid
            "long_press" -> coords("x", "y")?.let { "android-a11y-cli tap xy $it --long" } ?: return invalid
            "swipe" -> coords("x", "y", "x2", "y2")?.let { "android-a11y-cli gesture swipe $it" } ?: return invalid
            "type" -> "android-a11y-cli input text " + quote(text("text", ""))
            "scroll" -> {
                val direction = text("direction", "down").lowercase()
                if (direction !in setOf("up", "down", "left", "right")) return invalid
                val position = coords("x", "y") ?: return invalid
                "android-a11y-cli scroll xy $position --direction $direction"
            }
            "back" -> "android-a11y-cli input key BACK"
            "open_url" -> "android-open " + quote(text("url", ""))
            "open_app" -> return Plan.Rejected(Error.UNSUPPORTED)
            else -> return Plan.Rejected(Error.UNKNOWN)
        }
        return Plan.Command(command)
    }

    /** A rejected plan cannot reach the foreground/permission/host continuation. */
    fun <T> dispatch(plan: Plan, rejected: (Error) -> T, host: (String) -> T): T = when (plan) {
        is Plan.Rejected -> rejected(plan.error)
        is Plan.Command -> host(plan.value)
    }
}
