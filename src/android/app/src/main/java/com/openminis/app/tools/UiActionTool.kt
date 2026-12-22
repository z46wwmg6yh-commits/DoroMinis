package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import org.json.JSONObject

/**
 * [P5/screen-automation] Experimental entry #2: GUI-agent hands.
 *
 * One typed action per call, reusing the host accessibility CLI:
 *   tap / long_press → `android-a11y-cli tap xy x y [--long]`
 *   swipe            → `android-a11y-cli gesture swipe x1 y1 x2 y2`
 *   type             → `android-a11y-cli input text '<text>'`
 *   scroll           → `android-a11y-cli scroll xy x y --direction dir`
 *   back             → `android-a11y-cli input key BACK`
 *   open_url         → `android-open '<url>'`
 *
 * Coordinates are plain integers only (no shell interpolation). Gated by the
 * Screen automation switch (default OFF) and A11yAppPolicy. `open_app` is
 * intentionally left to the structured `app_launch` device tool.
 */
object UiActionTool {
    const val NAME = "ui_action"
    private const val LANE = "a11y-ui-tools"
    private const val TIMEOUT_MS = 30_000L

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Perform one UI action on the current foreground screen via the " +
            "accessibility service: tap / long_press coordinates, type text, swipe, scroll, " +
            "press back, or open an intent URL. Use with ui_read in a loop: read → act → " +
            "read again to verify. Requires Accessibility permission. Prefer structured device " +
            "tools (app_launch / app_open_link) when available. " +
            "Per-app policy is OFF by default; no built-in bank/payment blacklist. " +
            "Safety rejections include a finite retry delay; do not busy-loop retries.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary, e.g. 'Tap the send button'."),
            "action" to AgentToolParam("string", "One of: tap, long_press, type, swipe, scroll, back, open_url."),
            "x" to AgentToolParam("integer", "X coordinate in screen pixels (required for tap, long_press, swipe, scroll; integer 0..2147483647)."),
            "y" to AgentToolParam("integer", "Y coordinate in screen pixels (required for tap, long_press, swipe, scroll; integer 0..2147483647)."),
            "x2" to AgentToolParam("integer", "Swipe end X."),
            "y2" to AgentToolParam("integer", "Swipe end Y."),
            "text" to AgentToolParam("string", "Text to type (for type)."),
            "direction" to AgentToolParam("string", "up | down | left | right (for scroll)."),
            "url" to AgentToolParam("string", "Intent URL (for open_url, e.g. https://…, tel:, geo:)."),
        ),
        required = listOf("tool_title", "action"),
    )

    private fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun coordinate(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return UiCoordinates.parse(obj.get(key))
    }

    private val SCROLL_DIRECTIONS = setOf("up", "down", "left", "right")

    fun execute(context: Context, argsJson: String, sessionId: String? = null): ToolExecutionResult =
        UiSafetyExecution.run(NAME, sessionId, argsJson) { executeGuarded(context, argsJson, sessionId) }

    private fun executeGuarded(context: Context, argsJson: String, sessionId: String?): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrElse {
            return ToolExecutionResult("Error: invalid JSON arguments (details omitted).", false)
        }
        val action = obj.optString("action").lowercase()
        val toolTitle = "ui_action"
        when (val verdict = com.openminis.app.accessibility.A11yAppPolicy.verdictForForeground()) {
            is com.openminis.app.accessibility.A11yAppPolicy.Verdict.Blocked ->
                return ToolExecutionResult(
                    com.openminis.app.accessibility.A11yAppPolicy.blockedMessage(verdict, NAME),
                    false, toolTitle = toolTitle,
                )
            else -> Unit
        }

        fun coords(vararg keys: String): String? {
            val out = ArrayList<Int>(keys.size)
            for (key in keys) out.add(coordinate(obj, key) ?: return null)
            return out.joinToString(" ")
        }

        val invalidArgs = ToolExecutionResult(
            "Error: bad action arguments — coordinates (including scroll x/y) must be JSON integers in 0..2147483647, " +
                "direction must be one of ${SCROLL_DIRECTIONS.joinToString("/")}. " +
                "(支持: tap/long_press/type/swipe/scroll/back/open_url)",
            false, toolTitle = toolTitle,
        )
        val cmd: String = when (action) {
            "tap" -> coords("x", "y")?.let { "android-a11y-cli tap xy $it" } ?: return invalidArgs
            "long_press" -> coords("x", "y")?.let { "android-a11y-cli tap xy $it --long" } ?: return invalidArgs
            "swipe" -> coords("x", "y", "x2", "y2")?.let { "android-a11y-cli gesture swipe $it" } ?: return invalidArgs
            "type" -> "android-a11y-cli input text " + shQuote(obj.optString("text"))
            "scroll" -> {
                val direction = obj.optString("direction", "down").lowercase()
                if (direction !in SCROLL_DIRECTIONS) return invalidArgs
                val position = coords("x", "y") ?: return invalidArgs
                "android-a11y-cli scroll xy $position --direction $direction"
            }
            "back" -> "android-a11y-cli input key BACK"
            "open_url" -> "android-open " + shQuote(obj.optString("url"))
            "open_app" -> return ToolExecutionResult(
                "Error: open_app is not supported by ui_action; use the structured app_launch device tool.",
                false, toolTitle = toolTitle,
            )
            else -> return ToolExecutionResult(
                "Error: unknown action (支持: tap/long_press/type/swipe/scroll/back/open_url)",
                false, toolTitle = toolTitle,
            )
        }
        val script = """
            if [ -x /usr/local/bin/android-a11y-cli ]; then
              $cmd 2>&1
            else
              echo "android-a11y-cli not available in sandbox"
              exit 127
            fi
        """.trimIndent()
        return runCatching {
            val result = kotlinx.coroutines.runBlocking {
                com.openminis.app.sandbox.ExecutionCoordinator.execute(
                    sessionId = sessionId ?: LANE,
                    command = script,
                    timeout = TIMEOUT_MS,
                )
            }
            val trimmed = result.output.trim().ifBlank { "(无输出)" }
            // Host output/errors may echo the typed credential or URL. Never return it.
            val body = if (action == "type" || action == "open_url") {
                if (result.exitCode == 0) "UI action completed (input omitted)."
                else "Error: UI action failed (input and host output omitted)."
            } else trimmed
            ToolExecutionResult(body, result.exitCode == 0, toolTitle = "ui_action: $action")
        }.getOrElse {
            ToolExecutionResult("Error: UI action execution failed (details omitted).", false, toolTitle = "ui_action")
        }
    }
}
