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
        require(ManualWorkflowPolicy.supported(definition)) { "仅支持纯人工步骤；模型执行与自动验收尚未接入" }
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
        require(ManualWorkflowPolicy.supported(definition)) { "此模板含模型步骤或自动验收，当前未接入；不会执行" }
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
                require(ManualWorkflowPolicy.canBegin(r.state, attempt?.state)) { "不能启动此步骤" }
                dao.insertAttempt(WorkflowStepAttemptEntity(UUID.randomUUID().toString(), id, step.id,
                    dao.nextAttemptNo(id, step.id), "MANUAL", null, null, null, "WAITING_USER",
                    null, now, null, null))
                dao.updateRun(id, "WAITING_USER", "NOT_RUN", r.startedAt ?: now, null, null)
            }
            Action.CONFIRM_EXECUTION -> {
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

    fun renderedQuery(snapshot: Snapshot, step: WorkflowModel.Step): String {
        val json = JSONObject(snapshot.run.paramsJson ?: "{}")
        val params = snapshot.definition.params.associateWith { json.optString(it) }
        return WorkflowModel.render(step.queryTemplate, params)
    }

    companion object {
        // Settings-owned local runs, not a fabricated chat session and never a model session.
        const val LOCAL_OWNER = "workflow-local-manual"
    }
}
