package io.github.nanomuse.hub

import android.content.Context
import android.os.Build
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import com.openminis.app.service.AgentForegroundService
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * [P4/hub] What another device may ask of this phone — SAFE FIRST SLICE.
 *
 * Implemented: `info`, `task`, `task.status`, `stop`.
 * Everything else (`shell`, `files`, `file.get`, `file.put`, `open`, `screen`,
 * `notify`, `approve`, `approve.any`) is REFUSED with `not_allowed` — the
 * approval gate (RiskGate / Grants) has not been ported yet, so remote code
 * execution and file/screen access stay unavailable.
 *
 * `info` always answers. Any other action requires "remote control" to be on
 * (default OFF) and is still limited to the list above. Tasks run in a fresh
 * session of their own, never in the user's private chats.
 */
object HubActions {
    private const val TAG = "HubActions"
    private const val TASK_TIMEOUT_MS = 10 * 60 * 1000L
    private const val PREFS = "doro_hub"
    private val running = HubTasks()

    class Refused(val code: String, message: String) : Exception(message)

    fun handle(context: Context, call: IncomingCall) {
        if (call.action == "info") {
            call.result(info(context))
            return
        }
        if (!Hub.remoteControl(context)) {
            call.fail("not_allowed", "${Hub.name(context)} is set not to be operated from other devices")
            return
        }
        AppLogger.info(TAG, "${call.senderName} → ${call.action}")
        try {
            when (call.action) {
                "task" -> call.result(task(context, call))
                "task.status" -> call.result(taskStatus(context, call))
                "stop" -> call.result(JSONObject().put("stopped", stop(context, call)))
                else -> call.fail("not_allowed", "this phone does not allow '${call.action}' (approval gate not available yet)")
            }
        } catch (e: Refused) {
            call.fail(e.code, e.message ?: e.code)
        } catch (t: Throwable) {
            AppLogger.warning(TAG, "${call.action} failed: ${t.javaClass.simpleName}: ${t.message}")
            call.fail("failed", t.message?.take(200) ?: t.javaClass.simpleName)
        }
    }

    // ── info ───────────────────────────────────────────────────────────────

    fun info(context: Context): JSONObject = JSONObject()
        .put("name", Hub.name(context))
        .put("os", "Android ${Build.VERSION.RELEASE}")
        .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
        .put("app", "DoroMinis ${Hub.VERSION}")
        .put("actions", JSONArray(Hub.ACTIONS))
        .put("note", "this build allows info/task/task.status/stop only; shell/files/screen are refused")

    // ── a task for this phone's agent ──────────────────────────────────────

    private fun task(context: Context, call: IncomingCall): JSONObject {
        val text = call.args.optString("text").trim()
        if (text.isEmpty()) throw Refused("usage", "text is required")
        // [Doro fusion / hub approval gate] A device must be approved on THIS
        // phone before it may make the phone run a task. Unapproved devices are
        // refused and listed as pending in Settings -> Device hub.
        val senderDevice = call.from.optString("id")
        if (!HubGrantsStore.isApproved(context, senderDevice)) {
            runCatching { HubGrantsStore.noteRefused(context, senderDevice, call.senderName, text) }
            AppLogger.info(TAG, "task refused: device not approved on this phone")
            throw Refused("approval_required", "this phone has not approved this device yet; approve it on the phone")
        }
        val app = context.applicationContext as? MinisApp
        if (app == null || !app.subsystemsReady()) throw Refused("not_ready", "DoroMinis on the phone is still starting")
        val senderId = call.from.optString("id")
        val conversation = running.conversationKey(senderId, call.args.optString("conversation"))
        val sessionId = runBlocking { sessionFor(app, conversation, call.senderName) }
            ?: throw Refused("no_model", "the phone has no model configured for a task")
        return executeTask(app, call, text, conversation, sessionId)
    }

    private fun executeTask(
        context: MinisApp, call: IncomingCall, text: String, conversation: String, sessionId: String,
    ): JSONObject {
        val senderId = call.from.optString("id")
        call.event(JSONObject().put("stage", "thinking").put("session", sessionId))
        AgentForegroundService.startService(
            context, sessionCount = 1,
            toolStatus = context.getString(R.string.hub_task_from, call.senderName),
        )
        val prompt = HubTasks.prompt(
            text,
            prefix = if (call.senderKind == "web") null else context.getString(R.string.hub_task_prefix, call.senderName),
            language = call.args.optString("language"),
        )
        running.started(call.id, senderId, conversation, sessionId)
        // [Doro fusion / hub persistent tasks] keep a local record across restarts
        runCatching { HubTaskLog.start(context, call.id, call.senderName, conversation, sessionId) }
        var stoppedByRemote = false
        val result = try {
            runBlocking {
                HeadlessChatRunner.prompt(
                    context = context,
                    sessionId = sessionId,
                    text = prompt,
                    attachments = emptyList(),
                    thinkingLevel = null,
                    wait = true,
                    timeoutMs = TASK_TIMEOUT_MS,
                )
            }
        } finally {
            stoppedByRemote = running.finished(call.id)
        }
        if (stoppedByRemote) {
            runCatching { HubTaskLog.finish(context, call.id, "cancelled") }
            throw Refused("cancelled", "${call.senderName} stopped this task")
        }
        val answer = result.responseText?.trim().orEmpty()
        if (result.timedOut) {
            runCatching { HubTaskLog.finish(context, call.id, "timeout") }
            throw Refused("timeout", "the phone's agent did not finish within ten minutes")
        }
        if (result.status == "Error" && answer.isEmpty()) {
            runCatching { HubTaskLog.finish(context, call.id, "failed") }
            throw Refused("failed", "the phone's agent could not run this")
        }
        runCatching { HubTaskLog.finish(context, call.id, "done") }
        return JSONObject()
            .put("text", answer.ifBlank { "(no answer)" })
            .put("conversation", conversation)
            .put("session", sessionId)
            .put("device", Hub.name(context))
            .put("status", result.status)
    }

    private fun taskStatus(context: Context, call: IncomingCall): JSONObject {
        val senderId = call.from.optString("id")
        val id = call.args.optString("call").takeIf { it.isNotBlank() }
        val conversation = call.args.optString("conversation").takeIf { it.isNotBlank() }
        val session = running.find(senderId, id, conversation)
        return if (session == null) {
            JSONObject().put("status", "unknown")
        } else {
            JSONObject().put("status", "running").put("session", session)
        }
    }

    private fun stop(context: Context, call: IncomingCall): Boolean {
        val id = call.args.optString("call").takeIf { it.isNotBlank() }
        val conversation = call.args.optString("conversation").takeIf { it.isNotBlank() }
        return running.stop(call.from.optString("id"), id, conversation) { sessionId ->
            runBlocking { runCatching { HeadlessChatRunner.cancel(context, sessionId) }.getOrDefault(false) }
        }
    }

    /** One conversation per remote conversation id; never the user's private session. */
    private suspend fun sessionFor(app: MinisApp, conversation: String, sender: String): String? {
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "hub.session.$conversation"
        p.getString(key, null)?.let { existing ->
            if (runCatching { app.chatRepository.dao.getSession(existing) }.getOrNull() != null) return existing
        }
        val sessionId = createTaskSession(app, sender) ?: return null
        p.edit().putString(key, sessionId).apply()
        return sessionId
    }

    private suspend fun createTaskSession(app: MinisApp, sender: String): String? {
        val providers = app.providerRepositoryOrNull ?: return null
        val chat = app.chatRepositoryOrNull ?: return null
        val defaultGroupId = providers.defaultPrimaryGroupId
        val seedModelId = defaultGroupId
            ?.let { providers.group(it) }
            ?.let { g -> providers.availableMemberEntries(g).firstOrNull()?.model?.id }
            ?: providers.allVisibleEntries().firstOrNull()?.baseModel?.id
            ?: return null
        val session = chat.createSession(
            modelId = seedModelId,
            title = app.getString(R.string.hub_session_title, sender),
            memoryEnabled = MemoryGlobalPrefs.isGlobalEnabled(app),
        )
        chat.dao.updateSource(session.id, "scheduled")
        if (defaultGroupId != null) {
            chat.updateSessionBinding(session.id, """{"type":"group","groupId":"$defaultGroupId"}""", seedModelId)
        }
        return session.id
    }
}
