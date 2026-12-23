package com.openminis.app.agent.jobs

import android.content.Context
import com.openminis.app.R
import com.openminis.app.agent.userask.UserAskResolver
import com.openminis.app.agent.userask.UserAskResultStatus
import com.openminis.app.agent.userask.UserAskSettings
import com.openminis.app.agent.userask.UserAskToolRunner
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra multi-agent] The dispatch confirmation gate.
 *
 * It reuses the host's own ask pipeline (the same confirm card, timeout, Stop
 * handling and "only approved authorises it" rule the user_ask tool uses), so
 * there is no second approval mechanism to keep in sync: the delegation is
 * allowed only when the first result status is `approved`. Timeout, dismissal,
 * Stop or a missing session all mean NOT approved, and the caller refuses the
 * delegation instead of starting it.
 *
 * No persistence of its own: the card is the user's answer, nothing is stored.
 */
object MultiAgentDispatch {

    /** Task preview in the question; the full brief stays out of the card. */
    private const val MAX_TASK_PREVIEW = 240

    suspend fun confirmSpawn(
        context: Context,
        parentSessionId: String,
        toolId: String,
        agentName: String,
        task: String,
    ): Boolean {
        val preview = task.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_TASK_PREVIEW)
        val question = context.getString(
            R.string.multi_agent_spawn_confirm_question,
            agentName.ifBlank { "agent" },
            preview,
        )
        val impact = context.getString(R.string.multi_agent_spawn_confirm_impact)
        val args = JSONObject()
            .put(
                "questions",
                JSONArray().put(
                    JSONObject()
                        .put("type", "confirm")
                        .put("question", question)
                        .put("impact", impact)
                        .put("risk", "medium"),
                ),
            )
            .toString()
        val result = UserAskToolRunner.execute(
            argsJson = args,
            // Distinct from the delegation own tool id so nothing in the chat
            // looks this ask up as the delegate call itself.
            toolCallId = "spawn_confirm_" + toolId.take(24),
            sessionId = parentSessionId,
            sessionTitle = null,
            timeoutMinutes = UserAskSettings.timeoutMinutes(context),
        )
        return UserAskResolver.statuses(result.output).firstOrNull() == UserAskResultStatus.APPROVED
    }
}
