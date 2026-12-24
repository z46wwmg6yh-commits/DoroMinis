package io.github.nanomuse.wechat

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import com.openminis.app.ui.chat.InputAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    private const val MAX_MODEL_ATTEMPTS = 4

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
        // [WeChat v2.3] Model fallback, reworked after real 429 storms:
        //  - candidates are instance-diverse (at most one entry per provider
        //    instance until every enabled instance was tried), so a broken /
        //    rate-limited gateway cannot eat all attempts;
        //  - entries that just failed are cooled down for 5 minutes and tried
        //    last (WeChatBot.cooledEntryIds);
        //  - attempt 0 sends the user's message via prompt(); later attempts
        //    switch the model with ChatViewModel.selectEntry and call
        //    HeadlessChatRunner.retry(...) so the same user message is NOT
        //    appended to the history again.
        val preferred = preferredEntry(app, context)
        val candidates = candidateModels(app, context, sessionId, preferred)
        if (candidates.isEmpty()) {
            AppLogger.warning(TAG, "no usable model entry for reply")
            return null
        }
        var lastStatus = ""
        for ((idx, entry) in candidates.withIndex()) {
            if (idx > 0 || (preferred != null && entry.id == preferred.id)) {
                val switched = switchEntryModel(context, sessionId, entry.id)
                if (!switched) {
                    AppLogger.warning(TAG, "switch to model #$idx failed")
                    continue
                }
            }
            val res: HeadlessChatRunner.PromptResult = try {
                if (idx == 0) {
                    HeadlessChatRunner.prompt(
                        context = context,
                        sessionId = sessionId,
                        text = text,
                        attachments = attachments,
                        wait = true,
                        timeoutMs = REPLY_TIMEOUT_MS,
                    )
                } else {
                    AppLogger.info(TAG, "retrying reply on fallback model #$idx")
                    val retried = HeadlessChatRunner.retry(
                        context = context,
                        sessionId = sessionId,
                        messageId = null,
                        wait = true,
                        timeoutMs = REPLY_TIMEOUT_MS,
                    )
                    if (retried.status == "Error") {
                        // No usable user message to retry (prompt() never got to
                        // create one) — fall back to a normal prompt.
                        HeadlessChatRunner.prompt(
                            context = context,
                            sessionId = sessionId,
                            text = text,
                            attachments = attachments,
                            wait = true,
                            timeoutMs = REPLY_TIMEOUT_MS,
                        )
                    } else retried
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.warning(TAG, "prompt failed: ${e.javaClass.simpleName}: ${e.message}")
                WeChatBot.markEntryCooled(context, entry.id)
                continue
            }
            lastStatus = res.status
            if (res.status == "Completed") {
                val txt = res.responseText?.trim()
                if (!txt.isNullOrEmpty()) {
                    WeChatBot.clearEntryCooldown(context, entry.id)
                    WeChatBot.setLastGoodEntry(context, entry.id)
                    return txt
                }
            } else {
                AppLogger.warning(TAG, "prompt status=${res.status} timedOut=${res.timedOut} attempt=$idx")
            }
            WeChatBot.markEntryCooled(context, entry.id)
        }
        AppLogger.warning(TAG, "no reply after ${candidates.size} model attempt(s), lastStatus=$lastStatus")
        return null
    }

    /** Switch the headless VM to [entryId] (persists the session binding). */
    private suspend fun switchEntryModel(context: Context, sessionId: String, entryId: String): Boolean {
        return try {
            withContext(Dispatchers.Main) {
                HeadlessChatRunner.viewModelFor(context, sessionId).selectEntry(entryId)
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.warning(TAG, "selectEntry failed: ${e.javaClass.simpleName}")
            false
        }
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
        context: Context,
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
        val cooled = runCatching { WeChatBot.cooledEntryIds(context) }.getOrDefault(emptySet())
        val primary = preferred ?: boundEntryId?.let { id -> all.find { it.id == id } }
        val lastGood = runCatching { WeChatBot.lastGoodEntryId(context) }
            .getOrNull()?.let { id -> all.find { it.id == id } ?: groupEntries.find { it.id == id } }
        // [WeChat v2.4] Fast path: a model that failed in the last 5 minutes is
        // NOT tried first — the last model that actually answered is promoted
        // ahead of the bound one, so a rate-limited Zen no longer costs every
        // reply a failed round-trip.
        val head = listOfNotNull(
            preferred?.takeIf { !cooled.contains(it.id) },
            lastGood?.takeIf { !cooled.contains(it.id) },
            primary?.takeIf { !cooled.contains(it.id) },
        )
        head.forEach { add(listOf(it)) }
        // One best entry from every OTHER enabled instance (diversity),
        // skipping entries that recently failed.
        val pool = (groupEntries + all).filter { !cooled.contains(it.id) }
        val seenInstances = HashSet<String>()
        primary?.let { seenInstances.add(it.providerInstanceId) }
        lastGood?.let { seenInstances.add(it.providerInstanceId) }
        for ((instId, entries) in pool.groupBy { it.providerInstanceId }) {
            if (instId in seenInstances) continue
            val pick = entries.sortedByDescending { it.baseModel.id == currentModelId }.firstOrNull() ?: continue
            if (out.size >= MAX_MODEL_ATTEMPTS) break
            add(listOf(pick))
            seenInstances.add(instId)
        }
        // Then the rest of the non-cooled pool, then cooled entries as last
        // resort (preferred/last-good/primary first among them).
        add(pool.sortedByDescending { it.baseModel.id == currentModelId })
        val cooledPool = (listOfNotNull(preferred, lastGood, primary) + groupEntries + all)
            .filter { cooled.contains(it.id) }
        add(cooledPool)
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
