package com.openminis.app.security

import android.content.Context
import com.openminis.app.R
import com.openminis.app.agent.userask.UserAskResolver
import com.openminis.app.agent.userask.UserAskResultStatus
import com.openminis.app.agent.userask.UserAskSettings
import com.openminis.app.agent.userask.UserAskToolRunner
import com.openminis.app.data.SessionPermissionPrefs
import com.openminis.app.tools.ToolExecutionResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra] The session permission safety gate.
 *
 * Called at the top of the real tool dispatch (`ChatViewModel.executeTool`),
 * BEFORE the existing per-tool dispatch and before any existing approval or
 * P5 safety check. It can only return a refusal; returning null lets the call
 * continue into the unchanged host path.
 *
 * The confirmation reuses the host's own ask pipeline (the same confirm card,
 * timeout, Stop handling and "only approved authorises it" rule that user_ask
 * and the sub agent spawn gate use), so there is no second approval system to
 * keep in sync. Deny, timeout, dismissal, Stop or a missing session all mean
 * NOT approved and the call is refused.
 *
 * Nothing is persisted here beyond the tier itself; a confirmation is not
 * remembered, so every gated call asks again.
 */
object SessionPermissionGate {

    /** Model-facing refusal when the tier is READ_ONLY. */
    internal fun readOnlyMessage(toolName: String): String =
        "Blocked by the session permission tier (read only): $toolName is not on the read-only list " +
            "for this app. It was NOT executed. Do not retry it; continue with read-only tools or " +
            "tell the user the session permission tier blocks this tool."

    /** Model-facing refusal when the user did not approve a CONFIRM-tier card. */
    internal fun deniedMessage(toolName: String): String =
        "Blocked: the user did not approve running $toolName. It was NOT executed. " +
            "Do not retry the same call; continue without it or ask the user in plain text."

    /**
     * Returns null when the call may proceed into the normal host path, or the
     * refusal result to hand back to the loop instead.
     */
    suspend fun check(
        context: Context,
        sessionId: String,
        toolId: String,
        toolName: String,
        toolTitle: String,
    ): ToolExecutionResult? =
        when (SessionPermissionPolicy.decision(SessionPermissionPrefs.mode(context), toolName)) {
            SessionPermissionDecision.ALLOW -> null
            SessionPermissionDecision.BLOCK -> ToolExecutionResult(
                readOnlyMessage(toolName),
                false,
                toolTitle = toolTitle,
            )
            SessionPermissionDecision.CONFIRM -> {
                val approved = confirm(context, sessionId, toolId, toolName, toolTitle)
                if (approved) null else ToolExecutionResult(
                    deniedMessage(toolName),
                    false,
                    toolTitle = toolTitle,
                )
            }
        }

    private suspend fun confirm(
        context: Context,
        sessionId: String,
        toolId: String,
        toolName: String,
        toolTitle: String,
    ): Boolean {
        val label = toolName + if (toolTitle.isNotBlank() && toolTitle != toolName) " · $toolTitle" else ""
        val args = JSONObject()
            .put(
                "questions",
                JSONArray().put(
                    JSONObject()
                        .put("type", "confirm")
                        .put("question", context.getString(R.string.session_permission_confirm_question, label))
                        .put("impact", context.getString(R.string.session_permission_confirm_impact))
                        .put("risk", "medium"),
                ),
            )
            .toString()
        val result = UserAskToolRunner.execute(
            argsJson = args,
            // Distinct from the gated call own id so nothing in the chat looks
            // this ask up as the tool call itself.
            toolCallId = "perm_confirm_" + toolId.take(24),
            sessionId = sessionId,
            sessionTitle = null,
            timeoutMinutes = UserAskSettings.timeoutMinutes(context),
        )
        return UserAskResolver.statuses(result.output).firstOrNull() == UserAskResultStatus.APPROVED
    }
}
