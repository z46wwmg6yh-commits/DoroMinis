package io.github.nanomuse.wechat

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import com.openminis.app.ui.chat.InputAttachment

/**
 * [WeChat/iLink] Generates the bot's reply by running the inbound text as a
 * normal user turn inside a per-peer DoroMinis session (headless, no UI
 * needed). The session is created once per WeChat user and reused, so the
 * bot keeps conversational context the same way a chat does.
 */
object WeChatReplyRunner {
    private const val TAG = "WeChatReplyRunner"
    private const val REPLY_TIMEOUT_MS = 120_000L
    /** [WeChat v2] How many models one reply may try before giving up. */
    private const val MAX_MODEL_ATTEMPTS = 3

    suspend fun reply(
        context: Context,
        userId: String,
        text: String,
        attachments: List<InputAttachment> = emptyList(),
    ): String? {
        val app = context.applicationContext as? MinisApp ?: return null
        if (!app.subsystemsReady()) {
            AppLogger.warning(TAG, "app subsystems not ready — skipping reply")
            return null
        }
        val sessionId = runCatching { sessionFor(context, app, userId) }.getOrNull() ?: run {
            AppLogger.warning(TAG, "no model/provider to answer with — skipping reply")
            return null
        }
        // [WeChat v2] Model fallback: the default group's first entry can be a
        // free model that is rate-limited (HTTP 429) at that moment. Try the
        // bound model first, then up to two other usable entries (rebinding
        // the session to the fallback before the retry). A completed reply
        // with text wins; otherwise the caller sends the "try again" notice.
        // [WeChat v2] A dedicated reply model chosen in settings goes first:
        // rebind the session to it before the first attempt so attempt 0 uses
        // it directly (otherwise the session's existing binding is tried).
        val preferred = preferredEntry(app, context)
        if (preferred != null) {
            runCatching {
                app.chatRepository.updateSessionBinding(
                    sessionId,
                    """{"type":"entry","entryId":"${preferred.id}"}""",
                    preferred.baseModel.id,
                )
            }
        }
        val candidates = candidateModels(app, sessionId, preferred)
        if (candidates.isEmpty()) {
            AppLogger.warning(TAG, "no usable model entry for reply")
            return null
        }
        var lastStatus = ""
        for ((idx, entry) in candidates.withIndex()) {
            if (idx > 0) {
                val rebound = runCatching {
                    app.chatRepository.updateSessionBinding(
                        sessionId,
                        """{"type":"entry","entryId":"${entry.id}"}""",
                        entry.baseModel.id,
                    )
                }.isSuccess
                if (!rebound) {
                    AppLogger.warning(TAG, "rebind to fallback #$idx failed")
                    continue
                }
                AppLogger.info(TAG, "retrying reply on fallback model #$idx")
            }
            val res = try {
                HeadlessChatRunner.prompt(
                    context = context,
                    sessionId = sessionId,
                    text = text,
                    attachments = attachments,
                    wait = true,
                    timeoutMs = REPLY_TIMEOUT_MS,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.warning(TAG, "prompt failed: ${e.javaClass.simpleName}: ${e.message}")
                continue
            }
            lastStatus = res.status
            if (res.status == "Completed") {
                val txt = res.responseText?.trim()
                if (!txt.isNullOrEmpty()) return txt
            } else {
                AppLogger.warning(TAG, "prompt status=${res.status} timedOut=${res.timedOut} attempt=$idx")
            }
        }
        AppLogger.warning(TAG, "no reply after ${candidates.size} model attempt(s), lastStatus=$lastStatus")
        return null
    }

    /**
     * Candidate models for one reply, most-preferred first, at most
     * [MAX_MODEL_ATTEMPTS], de-duplicated by entry id. Pure local reads: no
     * network, no provider probe.
     */
    /** Entry picked in the WeChat Bot settings page, if it is still usable. */
    private fun preferredEntry(app: MinisApp, context: Context): ModelEntry? {
        val id = WeChatBot.replyEntryId(context) ?: return null
        return runCatching {
            app.providerRepository.allVisibleEntries().find { it.id == id }
        }.getOrNull()
    }

    private suspend fun candidateModels(
        app: MinisApp,
        sessionId: String,
        preferred: ModelEntry?,
    ): List<ModelEntry> {
        val repo = app.providerRepository
        val session = runCatching { app.chatRepository.getSession(sessionId) }.getOrNull()
        val currentModelId = preferred?.baseModel?.id ?: session?.modelId.orEmpty()
        val binding = session?.modelBinding.orEmpty()
        val boundEntryId = Regex("\"entryId\"\\s*:\\s*\"([^\"]+)\"").find(binding)?.groupValues?.getOrNull(1)
        val groupId = Regex("\"groupId\"\\s*:\\s*\"([^\"]+)\"").find(binding)?.groupValues?.getOrNull(1)
        val out = LinkedHashMap<String, ModelEntry>()
        fun add(entries: List<ModelEntry>) {
            for (e in entries) {
                if (out.size >= MAX_MODEL_ATTEMPTS) return
                if (!out.containsKey(e.id)) out[e.id] = e
            }
        }
        val all = runCatching { repo.allVisibleEntries() }.getOrDefault(emptyList())
        val group = groupId?.let { gid -> runCatching { repo.group(gid) }.getOrNull() }
        val groupEntries = group?.let { g -> runCatching { repo.availableMemberEntries(g) }.getOrDefault(emptyList()) }
            .orEmpty()
        if (preferred != null) add(listOf(preferred))
        if (!boundEntryId.isNullOrBlank()) add(listOfNotNull(all.find { it.id == boundEntryId }))
        add(groupEntries.sortedByDescending { it.baseModel.id == currentModelId })
        add(all.sortedByDescending { it.baseModel.id == currentModelId })
        return out.values.toList().take(MAX_MODEL_ATTEMPTS)
    }

    private suspend fun sessionFor(context: Context, app: MinisApp, userId: String): String? {
        WeChatBot.sessionFor(context, userId)?.let { sid ->
            if (app.chatRepository.getSession(sid) != null) return sid
        }
        val defaultGroupId = app.providerRepository.defaultPrimaryGroupId
        val replyEntry = preferredEntry(app, context)
        val seedModelId =
            replyEntry?.baseModel?.id
                ?: defaultGroupId
                    ?.let { gid -> app.providerRepository.group(gid) }
                    ?.let { g -> app.providerRepository.availableMemberEntries(g).firstOrNull()?.baseModel?.id }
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
