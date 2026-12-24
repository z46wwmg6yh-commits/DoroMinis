package io.github.nanomuse.wechat

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger

/**
 * [WeChat/iLink] Generates the bot's reply by running the inbound text as a
 * normal user turn inside a per-peer DoroMinis session (headless, no UI
 * needed). The session is created once per WeChat user and reused, so the
 * bot keeps conversational context the same way a chat does.
 */
object WeChatReplyRunner {
    private const val TAG = "WeChatReplyRunner"
    private const val REPLY_TIMEOUT_MS = 120_000L

    suspend fun reply(context: Context, userId: String, text: String): String? {
        val app = context.applicationContext as? MinisApp ?: return null
        if (!app.subsystemsReady()) {
            AppLogger.warning(TAG, "app subsystems not ready — skipping reply")
            return null
        }
        val sessionId = runCatching { sessionFor(context, app, userId) }.getOrNull() ?: run {
            AppLogger.warning(TAG, "no model/provider to answer with — skipping reply")
            return null
        }
        val res = runCatching {
            HeadlessChatRunner.prompt(
                context = context,
                sessionId = sessionId,
                text = text,
                wait = true,
                timeoutMs = REPLY_TIMEOUT_MS,
            )
        }.getOrElse {
            AppLogger.warning(TAG, "prompt failed: ${it.javaClass.simpleName}: ${it.message}")
            return null
        }
        if (res.status != "Completed") {
            AppLogger.warning(TAG, "prompt status=${res.status} timedOut=${res.timedOut}")
        }
        return res.responseText?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun sessionFor(context: Context, app: MinisApp, userId: String): String? {
        WeChatBot.sessionFor(context, userId)?.let { sid ->
            if (app.chatRepository.getSession(sid) != null) return sid
        }
        val defaultGroupId = app.providerRepository.defaultPrimaryGroupId
        val seedModelId =
            defaultGroupId
                ?.let { gid -> app.providerRepository.group(gid) }
                ?.let { g -> app.providerRepository.availableMemberEntries(g).firstOrNull()?.model?.id }
                ?: app.providerRepository.allVisibleEntries().firstOrNull()?.baseModel?.id
                ?: return null
        val title = "微信 · " + userId.filter { it.isLetterOrDigit() }.takeLast(8)
        val session = app.chatRepository.createSession(
            modelId = seedModelId,
            title = title,
            memoryEnabled = MemoryGlobalPrefs.isGlobalEnabled(app),
        )
        app.chatRepository.dao.updateSource(session.id, "wechat")
        if (defaultGroupId != null) {
            runCatching {
                app.chatRepository.updateSessionBinding(
                    session.id,
                    """{"type":"group","groupId":"$defaultGroupId"}""",
                    seedModelId,
                )
            }
        }
        WeChatBot.setSessionFor(context, userId, session.id)
        return session.id
    }
}
