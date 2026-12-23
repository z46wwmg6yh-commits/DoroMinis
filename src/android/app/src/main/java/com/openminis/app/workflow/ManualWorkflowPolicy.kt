package com.openminis.app.workflow

/** Fail-closed policy for the local, human-only runner. No tools or model dispatch. */
object ManualWorkflowPolicy {
    fun supported(definition: WorkflowModel.Definition): Boolean =
        definition.validate().isEmpty() && definition.steps.all {
            it.manual && it.agent.isNullOrBlank() && it.capabilities.isNullOrBlank() && it.checks.isEmpty()
        }

    fun canBegin(run: String, step: String?): Boolean =
        run == "READY" && step == null

    fun canConfirm(run: String, step: String?): Boolean =
        run == "WAITING_USER" && step == "WAITING_USER"

    fun canAccept(run: String, step: String?, acceptance: String): Boolean =
        run == "WAITING_USER" && step == "SUCCEEDED" && acceptance == "NOT_RUN"

    fun canCancel(state: String): Boolean =
        state in setOf("PENDING", "READY", "RUNNING", "WAITING_USER")

    fun canAdvance(execution: String, verdict: String?): Boolean =
        execution == "SUCCEEDED" && verdict == "PASS"
}
