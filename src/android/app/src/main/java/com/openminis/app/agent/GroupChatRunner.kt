package com.openminis.app.agent

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.GroupChatPrefs
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CancellationException

/**
 * [Doro fusion / Ultra AI group chat] REAL group-chat trial run.
 *
 * Explicitly started by the user (the settings page shows a confirm dialog
 * first). Creates one ordinary chat session ("群聊试跑 · <topic>") with the
 * app's current default model group, then walks the [GroupChatPolicy] speaker
 * plan turn by turn: each turn is one normal HeadlessChatRunner prompt that
 * asks the named member to speak as itself. It uses the same model path as a
 * normal chat (so the user's model/provider, tools and limits apply), does not
 * create any new agent roles, does not alter multi-agent dispatch settings,
 * and stops at [MAX_TURNS] turns or when cancelled.
 */
object GroupChatRunner {

    private const val TAG = "GroupChatRunner"
    const val MAX_TURNS = 12
    private const val TURN_TIMEOUT_MS = 120_000L
    private const val MAX_SPEECH_CHARS = 400

    data class Speech(val round: Int, val position: Int, val memberId: String, val name: String, val text: String)

    data class Outcome(
        val ok: Boolean,
        val sessionId: String?,
        val speeches: List<Speech>,
        val skippedTurns: Int,
        val message: String?,
    )

    suspend fun run(
        context: Context,
        config: GroupChatPolicy.Config,
        knownMemberIds: Collection<String>,
        names: Map<String, String>,
        topic: String,
    ): Outcome {
        val app = context.applicationContext as? MinisApp
            ?: return Outcome(false, null, emptyList(), 0, "app not ready")
        val plan = GroupChatPolicy.plan(config, knownMemberIds)
        if (plan.isEmpty()) return Outcome(false, null, emptyList(), 0, "group chat gate is closed")
        val turns = plan.take(MAX_TURNS)
        val skipped = plan.size - turns.size
        val sessionId = runCatching { newSession(app, topic) }.getOrNull()
            ?: return Outcome(false, null, emptyList(), skipped, "no usable model / session")
        val speeches = ArrayList<Speech>()
        for (t in turns) {
            val name = names[t.memberId] ?: t.memberId
            val history = speeches.takeLast(3).joinToString("\n") { "【${it.name}】${it.text}" }
            val prompt = buildString {
                append("【群聊试跑 · 第${t.round}轮 · 第${t.position}位】\n")
                append("话题：").append(topic.trim()).append("\n")
                if (history.isNotEmpty()) {
                    append("此前发言：\n").append(history).append("\n")
                }
                append("请以「").append(name).append("」的身份，围绕话题简短发表你的观点（不超过 200 字，直接给发言内容）。")
            }
            val res = try {
                HeadlessChatRunner.prompt(
                    context = context,
                    sessionId = sessionId,
                    text = prompt,
                    wait = true,
                    timeoutMs = TURN_TIMEOUT_MS,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.warning(TAG, "turn failed: ${e.javaClass.simpleName}")
                continue
            }
            val txt = res.responseText?.trim().orEmpty()
            if (res.status == "Completed" && txt.isNotEmpty()) {
                speeches.add(Speech(t.round, t.position, t.memberId, name, txt.take(MAX_SPEECH_CHARS)))
                GroupChatPrefs.appendHistory(context, topic, t.round, name, txt.take(MAX_SPEECH_CHARS), sessionId)
            }
        }
        return Outcome(true, sessionId, speeches, skipped, null)
    }

    private suspend fun newSession(app: MinisApp, topic: String): String? {
        val defaultGroupId = app.providerRepository.defaultPrimaryGroupId
        val seedModelId =
            defaultGroupId
                ?.let { gid -> app.providerRepository.group(gid) }
                ?.let { g -> app.providerRepository.availableMemberEntries(g).firstOrNull()?.baseModel?.id }
                ?: app.providerRepository.allVisibleEntries().firstOrNull()?.baseModel?.id
                ?: return null
        val title = "群聊试跑 · " + topic.trim().take(16)
        val session = app.chatRepository.createSession(
            modelId = seedModelId,
            title = title,
            memoryEnabled = MemoryGlobalPrefs.isGlobalEnabled(app),
        )
        if (defaultGroupId != null) {
            runCatching {
                app.chatRepository.updateSessionBinding(
                    session.id,
                    """{"type":"group","groupId":"$defaultGroupId"}""",
                    seedModelId,
                )
            }
        }
        return session.id
    }
}
