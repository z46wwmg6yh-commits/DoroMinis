package com.openminis.app.workflow

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.artifacts.ArtifactPathPolicy
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CancellationException

/**
 * [Doro fusion / Ultra workflow model steps] Runs the current MODEL step of a
 * workflow run through the app's normal model path.
 *
 * What it does, in order:
 *  1. [ManualWorkflowRuntime.startModelStep] — checks the run is READY, the
 *     step is a model step and it has no attempt yet; records a RUNNING MODEL
 *     attempt and moves the run to RUNNING.
 *  2. Creates an ordinary chat session ("工作流 · <step title>") bound to the
 *     app's current default model group — the same model a normal chat would
 *     use, so the user's provider, tools and limits apply.
 *  3. Sends the rendered step prompt once and waits for the reply.
 *  4. [ManualWorkflowRuntime.finishModelStep] — records the reply (first
 *     [ManualWorkflowRuntime.MAX_MODEL_OUTPUT] chars) and leaves the step
 *     SUCCEEDED / WAITING_USER so the user still accepts it by hand; a failed
 *     or empty reply marks the run FAILED with the reason.
 *
 * Nothing here runs a tool by itself, retries silently, or accepts a step on
 * the user's behalf.
 */
object ModelStepRunner {

    private const val TAG = "ModelStepRunner"
    const val TURN_TIMEOUT_MS = 180_000L

    data class Outcome(val ok: Boolean, val message: String)

    suspend fun run(context: Context, runId: String): Outcome {
        val app = context.applicationContext as? MinisApp
            ?: return Outcome(false, "应用尚未就绪")
        val runtime = ManualWorkflowRuntime(AppDatabase.getInstance(context))
        val start = try {
            runtime.startModelStep(runId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Outcome(false, e.message ?: "模型步骤无法开始")
        }
        val sessionId = try {
            newSession(app, start.stepTitle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (sessionId == null) {
            runtime.finishModelStep(runId, start.attemptId, ok = false, output = null, error = "没有可用的模型/会话")
            return Outcome(false, "没有可用的模型/会话")
        }
        val res = try {
            HeadlessChatRunner.prompt(
                context = context,
                sessionId = sessionId,
                text = start.prompt,
                wait = true,
                timeoutMs = TURN_TIMEOUT_MS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.warning(TAG, "prompt failed: ${e.javaClass.simpleName}")
            runtime.finishModelStep(runId, start.attemptId, ok = false, output = null, error = e.message ?: e.javaClass.simpleName)
            return Outcome(false, "模型调用失败：${e.message ?: e.javaClass.simpleName}")
        }
        val text = res.responseText?.trim().orEmpty()
        if (res.status != "Completed" || text.isEmpty()) {
            val why = if (res.timedOut) "超时" else res.status
            runtime.finishModelStep(runId, start.attemptId, ok = false, output = null, error = why)
            return Outcome(false, "模型没有返回有效回复：$why")
        }
        runtime.finishModelStep(runId, start.attemptId, ok = true, output = text, error = null)
        // [Doro fusion / Ultra workflow auto acceptance] A model step that
        // declares checks gets them evaluated right after the reply, over that
        // step's session workspace; the run then advances or fails on the
        // result. A failure here is recorded, never retried.
        if (start.checks.isNotEmpty()) {
            val report = try {
                AcceptanceEngine.run(
                    start.checks,
                    workspaceOf(context, sessionId),
                    workspaceReader(workspaceOf(context, sessionId)),
                    WorkflowCommand.approvedRunner(java.io.File(context.cacheDir, "workflow-cmd").apply { mkdirs() }),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AcceptanceEngine.Report(
                    listOf(
                        AcceptanceEngine.Outcome(
                            "harness", AcceptanceEngine.Verdict.ERROR,
                            "checks could not run: ${e.message ?: e.javaClass.simpleName}",
                        ),
                    ),
                )
            }
            runtime.recordModelChecks(runId, start.attemptId, report.outcomes)
            return if (report.passed) Outcome(true, text.take(400))
            else Outcome(false, "自动验收未通过：${report.verdict.name}")
        }
        return Outcome(true, text.take(400))
    }

    /** The chat session workspace a workflow model step ran in. */
    private fun workspaceOf(context: Context, sessionId: String): java.io.File =
        java.io.File(java.io.File(context.filesDir, "minis-sessions"), "$sessionId/workspace")

    /** Reads a relative path inside [root] only — nothing outside it. */
    private fun workspaceReader(root: java.io.File): AcceptanceEngine.Reader =
        AcceptanceEngine.Reader { rel ->
            runCatching {
                ArtifactPathPolicy.resolveWithin(root, rel)?.takeIf { it.isFile }?.readBytes()
            }.getOrNull()
        }

    private suspend fun newSession(app: MinisApp, stepTitle: String): String? {
        val defaultGroupId = app.providerRepository.defaultPrimaryGroupId
        val seedModelId =
            defaultGroupId
                ?.let { gid -> app.providerRepository.group(gid) }
                ?.let { g -> app.providerRepository.availableMemberEntries(g).firstOrNull()?.baseModel?.id }
                ?: app.providerRepository.allVisibleEntries().firstOrNull()?.baseModel?.id
                ?: return null
        val session = app.chatRepository.createSession(
            modelId = seedModelId,
            title = "工作流 · " + stepTitle.take(24),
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
