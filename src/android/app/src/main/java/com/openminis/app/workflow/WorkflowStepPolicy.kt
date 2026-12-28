package com.openminis.app.workflow

/**
 * [Doro fusion / Ultra workflow model steps] Pure policy for the two step
 * kinds a run may contain:
 *
 *  - **manual** (`step.manual == true`): the user does the work and confirms.
 *  - **model** (`step.manual == false`): the app runs the rendered prompt
 *    through the normal model path, records the reply as the step output, and
 *    the user still accepts or rejects the step by hand.
 *
 * Deliberately NOT allowed yet (returns false, the runtime refuses):
 *  - sub agent routing (`agent` / `capabilities` set) — the model step uses the
 *    app's current default model group, like a normal chat;
 * Model steps MAY declare acceptance checks: right after the model replies the
 * runner evaluates them with [AcceptanceEngine] over that step's session
 * workspace and records the outcomes (manual steps still may not — validate()
 * rejects checks on them). Sub agent routing stays unsupported.
 */
object WorkflowStepPolicy {

    fun isModelStep(step: WorkflowModel.Step): Boolean = !step.manual

    /** Both kinds are runnable when they carry no unwired extras. */
    fun supported(definition: WorkflowModel.Definition): Boolean =
        definition.validate().isEmpty() && definition.steps.all { step ->
            step.agent.isNullOrBlank() && step.capabilities.isNullOrBlank()
        }

    /**
     * A model step can start only when the run is READY (nothing in flight)
     * and the step has no attempt yet — one attempt per step, no silent retry.
     * A failed model attempt leaves the run FAILED; the user starts a new run.
     */
    fun canRunModel(runState: String, attemptState: String?): Boolean =
        runState == "READY" && attemptState == null
}
