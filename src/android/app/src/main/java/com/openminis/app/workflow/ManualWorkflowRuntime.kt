package com.openminis.app.workflow

import androidx.room.withTransaction
import com.openminis.app.data.db.*
import org.json.JSONObject
import java.util.UUID

/** Real DB-backed human workflow. Deliberately has no model/tool/file executor. */
class ManualWorkflowRuntime(private val db: AppDatabase) {
    private val dao = db.workflowDao()
    data class Snapshot(
        val run: WorkflowRunEntity,
        val definition: WorkflowModel.Definition,
        val attempts: List<WorkflowStepAttemptEntity>,
        val results: List<AcceptanceResultEntity>,
    ) {
        val currentIndex: Int get() = definition.steps.indexOfFirst { step ->
            val attempt = attempts.lastOrNull { it.stepId == step.id }
            val result = results.lastOrNull { it.stepId == step.id && it.attemptNo == attempt?.attemptNo }
            !ManualWorkflowPolicy.canAdvance(attempt?.state ?: "PENDING", result?.verdict)
        }
        val currentStep: WorkflowModel.Step? get() = definition.steps.getOrNull(currentIndex)
        val currentAttempt: WorkflowStepAttemptEntity? get() = currentStep?.let { step ->
            attempts.lastOrNull { it.stepId == step.id }
        }
    }

    suspend fun history(): List<WorkflowRunEntity> = dao.runsForSession(LOCAL_OWNER)

    suspend fun load(id: String): Snapshot = db.withTransaction { snapshot(id) }

    private suspend fun snapshot(id: String): Snapshot {
        val run = requireNotNull(dao.getRun(id)) { "运行记录不可用" }
        require(run.ownerSessionId == LOCAL_OWNER) { "不支持此运行来源" }
        val version = requireNotNull(dao.getVersion(run.templateId, run.templateVersion)) { "模板版本不可用" }
        val definition = requireNotNull(WorkflowCodec.decode(version.definitionJson)) { "模板格式不可用" }
        require(WorkflowModel.definitionSha256(definition) == version.contentSha256) { "模板完整性检查失败" }
        require(WorkflowStepPolicy.supported(definition)) { "此模板含不支持的步骤配置；不会执行" }
        val params = JSONObject(run.paramsJson ?: "{}")
        require(WorkflowModel.missingParams(definition, definition.params.associateWith { params.optString(it) }).isEmpty()) {
            "运行参数不可用"
        }
        return Snapshot(run, definition, dao.attempts(id), dao.results(id))
    }

    suspend fun create(templateId: String, params: Map<String, String>): String = db.withTransaction {
        val template = requireNotNull(dao.getTemplate(templateId)) { "模板不可用" }
        val version = requireNotNull(dao.getVersion(templateId, template.currentVersion)) { "模板版本不可用" }
        val definition = requireNotNull(WorkflowCodec.decode(version.definitionJson)) { "模板格式不可用" }
        require(WorkflowModel.definitionSha256(definition) == version.contentSha256) { "模板完整性检查失败" }
        require(WorkflowStepPolicy.supported(definition)) { "此模板含不支持的步骤配置；不会执行" }
        require(WorkflowModel.missingParams(definition, params).isEmpty()) { "请填写全部模板参数" }
        val json = JSONObject()
        definition.params.forEach { json.put(it, params.getValue(it)) }
        val id = UUID.randomUUID().toString()
        dao.insertRun(WorkflowRunEntity(id, templateId, version.version, LOCAL_OWNER, null,
            json.toString(), "READY", "NOT_RUN", null, System.currentTimeMillis(), null, null, null))
        id
    }

    enum class Action { BEGIN, CONFIRM_EXECUTION, ACCEPT_PASS, ACCEPT_FAIL, CANCEL }

    suspend fun act(id: String, action: Action, note: String = "") = db.withTransaction {
        val now = System.currentTimeMillis()
        val r = requireNotNull(dao.getRun(id)) { "运行记录不可用" }
        require(r.ownerSessionId == LOCAL_OWNER) { "不支持此运行来源" }
        if (action == Action.CANCEL) {
            require(ManualWorkflowPolicy.canCancel(r.state)) { "此运行已结束" }
            dao.attempts(id).filter { it.state in setOf("PENDING", "READY", "RUNNING", "WAITING_USER") }.forEach {
                dao.finishAttempt(it.id, "CANCELLED", now, null, null, null)
            }
            dao.updateRun(id, "CANCELLED", r.acceptanceState, r.startedAt, now, null)
            return@withTransaction
        }
        val s = snapshot(id)
        val step = requireNotNull(s.currentStep) { "没有待推进步骤" }
        val attempt = s.currentAttempt
        when (action) {
            Action.BEGIN -> {
                require(step.manual) { "这是模型步骤：请用「用模型执行此步骤」" }
                require(ManualWorkflowPolicy.canBegin(r.state, attempt?.state)) { "不能启动此步骤" }
                dao.insertAttempt(WorkflowStepAttemptEntity(UUID.randomUUID().toString(), id, step.id,
                    dao.nextAttemptNo(id, step.id), "MANUAL", null, null, null, "WAITING_USER",
                    null, now, null, null))
                dao.updateRun(id, "WAITING_USER", "NOT_RUN", r.startedAt ?: now, null, null)
            }
            Action.CONFIRM_EXECUTION -> {
                require(step.manual) { "模型步骤无需人工确认执行" }
                require(ManualWorkflowPolicy.canConfirm(r.state, attempt?.state)) { "步骤不在待确认状态" }
                dao.finishAttempt(requireNotNull(attempt).id, "SUCCEEDED", now, null, null, null)
                // Execution confirmation never creates an acceptance PASS.
                dao.updateRun(id, "WAITING_USER", "NOT_RUN", r.startedAt, null, null)
            }
            Action.ACCEPT_PASS, Action.ACCEPT_FAIL -> {
                require(ManualWorkflowPolicy.canAccept(r.state, attempt?.state, r.acceptanceState)) { "步骤尚未完成或已验收" }
                require(note.isNotBlank() && note.length <= 2000) { "请填写 1–2000 字人工验收依据" }
                val pass = action == Action.ACCEPT_PASS
                dao.insertResult(AcceptanceResultEntity(UUID.randomUUID().toString(), id, step.id,
                    requireNotNull(attempt).attemptNo, "manual-review", 1, if (pass) "PASS" else "FAIL",
                    null, "人工验收（非自动文件/命令检查）：" + note.trim(), now))
                val finished = pass && s.currentIndex == s.definition.steps.lastIndex
                dao.updateRun(id, when { !pass -> "FAILED"; finished -> "SUCCEEDED"; else -> "READY" },
                    when { !pass -> "FAIL"; finished -> "PASS"; else -> "NOT_RUN" },
                    r.startedAt, if (!pass || finished) now else null, if (!pass) "人工验收未通过" else null)
            }
            Action.CANCEL -> error("unreachable")
        }
    }

    // ── [Doro fusion / Ultra workflow model steps] ─────────────────────────

    /** What a caller needs to run one model step: its attempt row and prompt. */
    data class ModelStepStart(
        val attemptId: String,
        val stepTitle: String,
        val prompt: String,
        /** Acceptance checks the step declared (empty = none). */
        val checks: List<AcceptanceEngine.Check> = emptyList(),
    )

    /**
     * Starts a MODEL attempt for the current step: the run must be READY, the
     * step must be a model step, and it must have no attempt yet (one attempt
     * per step; a failed one leaves the run FAILED, no silent retry).
     * Caller runs the prompt, then calls [finishModelStep].
     */
    suspend fun startModelStep(id: String): ModelStepStart = db.withTransaction {
        val now = System.currentTimeMillis()
        val r = requireNotNull(dao.getRun(id)) { "运行记录不可用" }
        require(r.ownerSessionId == LOCAL_OWNER) { "不支持此运行来源" }
        val s = snapshot(id)
        val step = requireNotNull(s.currentStep) { "没有待推进步骤" }
        require(WorkflowStepPolicy.isModelStep(step)) { "这一步是人工步骤" }
        require(WorkflowStepPolicy.canRunModel(r.state, s.currentAttempt?.state)) { "现在不能开始模型步骤" }
        val attemptId = UUID.randomUUID().toString()
        dao.insertAttempt(
            WorkflowStepAttemptEntity(
                attemptId, id, step.id, dao.nextAttemptNo(id, step.id), "MODEL", null, null, null,
                "RUNNING", null, now, null, null,
            ),
        )
        dao.updateRun(id, "RUNNING", "NOT_RUN", r.startedAt ?: now, null, null)
        ModelStepStart(attemptId, step.title, renderedQuery(s, step), step.checks)
    }

    /**
     * Records the model step result. Success leaves the run WAITING_USER with
     * the step SUCCEEDED — the human still accepts or rejects it with a note,
     * exactly like a manual step. Failure marks the run FAILED with the reason.
     */
    suspend fun finishModelStep(id: String, attemptId: String, ok: Boolean, output: String?, error: String?) =
        db.withTransaction {
            val now = System.currentTimeMillis()
            val r = requireNotNull(dao.getRun(id)) { "运行记录不可用" }
            require(r.ownerSessionId == LOCAL_OWNER) { "不支持此运行来源" }
            val attempt = dao.attempts(id).firstOrNull { it.id == attemptId }
            require(attempt != null && attempt.executionKind == "MODEL" && attempt.state == "RUNNING") {
                "模型步骤状态不符"
            }
            if (ok) {
                val manifest = JSONObject().put("text", (output ?: "").take(MAX_MODEL_OUTPUT)).toString()
                dao.finishAttempt(attemptId, "SUCCEEDED", now, null, null, manifest)
                dao.updateRun(id, "WAITING_USER", "NOT_RUN", r.startedAt ?: now, null, null)
            } else {
                val why = (error ?: "model step failed").take(500)
                dao.finishAttempt(attemptId, "FAILED", now, why, null, null)
                dao.updateRun(id, "FAILED", "NOT_RUN", r.startedAt ?: now, now, "模型步骤失败：" + why)
            }
        }

    /**
     * [Doro fusion / Ultra workflow auto acceptance] Records the outcome of
     * the checks a model step declared, after the model has replied, and moves
     * the run: all required checks pass → same as a manual PASS (next step
     * READY, or SUCCEEDED after the last step); any FAIL / ERROR → run FAILED.
     */
    suspend fun recordModelChecks(id: String, attemptId: String, outcomes: List<AcceptanceEngine.Outcome>) =
        db.withTransaction {
            val now = System.currentTimeMillis()
            val r = requireNotNull(dao.getRun(id)) { "运行记录不可用" }
            require(r.ownerSessionId == LOCAL_OWNER) { "不支持此运行来源" }
            val attempt = dao.attempts(id).firstOrNull { it.id == attemptId }
            require(attempt != null && attempt.executionKind == "MODEL" && attempt.state == "SUCCEEDED") {
                "模型步骤未成功，不能验收"
            }
            require(r.state == "WAITING_USER" && r.acceptanceState == "NOT_RUN") { "当前状态不能自动验收" }
            for (o in outcomes) {
                dao.insertResult(
                    AcceptanceResultEntity(
                        UUID.randomUUID().toString(), id, attempt.stepId, attempt.attemptNo,
                        o.checkId, 1, o.verdict.name, o.evidenceSha256, o.detail.take(2000), now,
                    ),
                )
            }
            val report = AcceptanceEngine.Report(outcomes)
            val s = snapshot(id)
            val finished = report.passed && s.currentIndex == s.definition.steps.lastIndex
            dao.updateRun(
                id,
                when {
                    !report.passed -> "FAILED"
                    finished -> "SUCCEEDED"
                    else -> "READY"
                },
                when {
                    !report.passed -> "FAIL"
                    finished -> "PASS"
                    else -> "NOT_RUN"
                },
                r.startedAt,
                if (!report.passed || finished) now else null,
                if (!report.passed) "自动验收未通过" else null,
            )
        }

    fun renderedQuery(snapshot: Snapshot, step: WorkflowModel.Step): String {
        val json = JSONObject(snapshot.run.paramsJson ?: "{}")
        val params = snapshot.definition.params.associateWith { json.optString(it) }
        return WorkflowModel.render(step.queryTemplate, params)
    }

    companion object {
        // Settings-owned local runs, not a fabricated chat session and never a model session.
        const val LOCAL_OWNER = "workflow-local-manual"

        /** Chars of model output kept in the attempt manifest. */
        const val MAX_MODEL_OUTPUT = 4000
    }
}
