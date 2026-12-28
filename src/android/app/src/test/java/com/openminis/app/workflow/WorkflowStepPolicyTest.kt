package com.openminis.app.workflow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the manual/model step policy of local workflow runs. */
class WorkflowStepPolicyTest {

    private fun manual() = WorkflowModel.Step(id = "s1", title = "人工", queryTemplate = "do it", manual = true)
    private fun model() = WorkflowModel.Step(id = "s2", title = "模型", queryTemplate = "write it", manual = false)

    @Test
    fun manualAndModelStepsAreBothSupported() {
        assertTrue(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(manual()))))
        assertTrue(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model()))))
        assertTrue(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(manual(), model()))))
        assertTrue(WorkflowStepPolicy.isModelStep(model()))
        assertFalse(WorkflowStepPolicy.isModelStep(manual()))
    }

    @Test
    fun unwiredExtrasAreStillRejected() {
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model().copy(agent = "x")))))
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model().copy(capabilities = "shell")))))
        // Empty definitions / duplicate ids / blank queries fail validate().
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(emptyList())))
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model(), model()))))
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model().copy(queryTemplate = " ")))))
    }

    @Test
    fun modelStepsMayDeclareChecksButManualStepsStillMayNot() {
        val check = AcceptanceEngine.Check("c1", AcceptanceEngine.Kind.FILE_EXISTS, "", "out.txt")
        assertTrue(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(model().copy(checks = listOf(check))))))
        // validate() rejects a manual step that declares checks (nothing to check).
        assertFalse(WorkflowStepPolicy.supported(WorkflowModel.Definition(listOf(manual().copy(checks = listOf(check))))))
    }

    @Test
    fun modelStepStartsOnlyFromReadyWithNoAttempt() {
        assertTrue(WorkflowStepPolicy.canRunModel("READY", null))
        assertFalse(WorkflowStepPolicy.canRunModel("READY", "SUCCEEDED"))
        assertFalse(WorkflowStepPolicy.canRunModel("WAITING_USER", null))
        assertFalse(WorkflowStepPolicy.canRunModel("RUNNING", null))
        assertFalse(WorkflowStepPolicy.canRunModel("FAILED", null))
    }
}
