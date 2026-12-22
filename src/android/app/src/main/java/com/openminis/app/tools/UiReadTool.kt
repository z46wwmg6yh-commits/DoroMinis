package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import org.json.JSONObject

/**
 * [P5/screen-automation] Experimental entry #2: GUI-agent eyes.
 *
 * Dumps a bounded snapshot of the foreground screen via the accessibility
 * tree (host `android-a11y-cli ui dump --compact --depth 12`). The agent then
 * acts through [UiActionTool] and reads again to verify.
 *
 * Gated by Settings → Agent Tools → Screen automation (default OFF) and the
 * per-app accessibility policy (A11yAppPolicy). The stable structured device
 * tools (app_launch / app_open_link …) remain the preferred path.
 */
object UiReadTool {
    const val NAME = "ui_read"
    const val MAX_CHARS = 12_000
    private const val LANE = "a11y-ui-tools"
    private const val TIMEOUT_MS = 30_000L

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Read a bounded snapshot of the current foreground screen via the " +
            "device accessibility tree (labels, texts, clickable nodes, positions). " +
            "Use with ui_action: read screen → decide → tap/type → read again to verify. " +
            "Requires the Accessibility service; returns a hint when missing. " +
            "Prefer the structured device tools (app_launch / app_open_link) when available. " +
            "Per-app policy is OFF by default; no built-in bank/payment blacklist. " +
            "Password/OTP fields are redacted on a best-effort basis, not general PII filtering.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary, e.g. 'Read current screen'."),
            "max_chars" to AgentToolParam("integer", "Optional cap on returned characters (default 6000, max 12000)."),
        ),
        required = listOf("tool_title"),
    )

    fun execute(context: Context, argsJson: String, sessionId: String? = null): ToolExecutionResult =
        UiSafetyExecution.run(NAME, sessionId, argsJson) { executeGuarded(context, argsJson, sessionId) }

    private fun executeGuarded(context: Context, argsJson: String, sessionId: String?): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrElse {
            return ToolExecutionResult("Error: invalid JSON arguments (details omitted).", false)
        }
        val cap = obj.optInt("max_chars", 6_000).coerceIn(1_000, MAX_CHARS)
        val toolTitle = "ui_read"
        when (val verdict = com.openminis.app.accessibility.A11yAppPolicy.verdictForForeground()) {
            is com.openminis.app.accessibility.A11yAppPolicy.Verdict.Blocked ->
                return ToolExecutionResult(
                    com.openminis.app.accessibility.A11yAppPolicy.blockedMessage(verdict, NAME),
                    false, toolTitle = toolTitle,
                )
            else -> Unit
        }
        val script = """
            if [ -x /usr/local/bin/android-a11y-cli ]; then
              android-a11y-cli ui dump --compact --depth 12 2>&1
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
            val exit = result.exitCode
            val sanitized = if (exit == 0) UiScreenOutput.sanitize(result.output.trim()) else null
            if (sanitized == null) return@runCatching ToolExecutionResult(
                "Error: screen read failed or returned unrecognized output; raw output withheld for privacy.", false,
                toolTitle = "ui_read",
            )
            var body = sanitized.take(cap)
            if (exit == 0) {
                val injection = runCatching {
                    com.openminis.app.knowledge.AppKnowledgeStore.onScreenRead(context, sessionId)
                }.getOrNull()
                if (!injection.isNullOrBlank()) body = "$body\n$injection"
            }
            if (body.isBlank()) body = "（屏幕为空或读屏失败——确认已授予无障碍权限：设置 → 权限）"
            ToolExecutionResult(body, exit == 0, toolTitle = toolTitle)
        }.getOrElse {
            ToolExecutionResult("Error: screen read execution failed (details omitted).", false, toolTitle = "ui_read")
        }
    }
}
