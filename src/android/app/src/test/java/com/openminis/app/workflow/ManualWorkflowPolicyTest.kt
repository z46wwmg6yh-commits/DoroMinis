package com.openminis.app.workflow

import org.junit.Assert.*
import org.junit.Test

class ManualWorkflowPolicyTest {
    private val manual = WorkflowModel.Step("one", "One", "Do it manually", manual = true)

    @Test fun acceptsOnlyPureHumanDefinitions() {
        assertTrue(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual))))
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(emptyList())))
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual.copy(manual = false)))))
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual.copy(agent = "helper")))))
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual.copy(capabilities = "shell")))))
    }

    @Test fun rejectsDuplicateOrUnknownStepDefinitions() {
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual, manual))))
        assertNull(WorkflowCodec.decode("workflow-def-v1\nunknown-step\nend\n"))
        assertFalse(ManualWorkflowPolicy.canBegin("UNKNOWN", null))
        assertFalse(ManualWorkflowPolicy.canConfirm("WAITING_USER", "UNKNOWN"))
    }

    @Test fun rejectsAutomaticChecksEvenOnHumanStep() {
        val check = AcceptanceEngine.Check(checkId = "file", kind = AcceptanceEngine.Kind.FILE_EXISTS, spec = "", relPath = "old.txt")
        assertFalse(ManualWorkflowPolicy.supported(WorkflowModel.Definition(listOf(manual.copy(checks = listOf(check))))))
    }

    @Test fun startsOnlyReadyUnattemptedStep() {
        assertTrue(ManualWorkflowPolicy.canBegin("READY", null))
        assertFalse(ManualWorkflowPolicy.canBegin("READY", "SUCCEEDED"))
        assertFalse(ManualWorkflowPolicy.canBegin("WAITING_USER", null))
    }

    @Test fun confirmsOnlyWaitingHumanAttempt() {
        assertTrue(ManualWorkflowPolicy.canConfirm("WAITING_USER", "WAITING_USER"))
        assertFalse(ManualWorkflowPolicy.canConfirm("READY", "WAITING_USER"))
        assertFalse(ManualWorkflowPolicy.canConfirm("WAITING_USER", "SUCCEEDED"))
    }

    @Test fun executionConfirmationIsNotAcceptancePass() {
        assertTrue(ManualWorkflowPolicy.canAccept("WAITING_USER", "SUCCEEDED", "NOT_RUN"))
        assertFalse(ManualWorkflowPolicy.canAdvance("SUCCEEDED", "NOT_RUN"))
        assertFalse(ManualWorkflowPolicy.canAdvance("SUCCEEDED", null))
        assertFalse(ManualWorkflowPolicy.canAccept("WAITING_USER", "WAITING_USER", "NOT_RUN"))
        assertFalse(ManualWorkflowPolicy.canAccept("WAITING_USER", "SUCCEEDED", "PASS"))
    }

    @Test fun acceptsOnlyExplicitPassOfExecutedStep() {
        assertTrue(ManualWorkflowPolicy.canAdvance("SUCCEEDED", "PASS"))
        listOf("NOT_RUN", "CHECKING", "FAIL", "ERROR").forEach {
            assertFalse(ManualWorkflowPolicy.canAdvance("SUCCEEDED", it))
        }
        assertFalse(ManualWorkflowPolicy.canAdvance("CANCELLED", "PASS"))
    }

    @Test fun cancelledOrFailedRunNeverResumes() {
        listOf("CANCELLED", "FAILED", "SUCCEEDED", "INTERRUPTED", "UNKNOWN").forEach {
            assertFalse(ManualWorkflowPolicy.canCancel(it))
            assertFalse(ManualWorkflowPolicy.canBegin(it, null))
            assertFalse(ManualWorkflowPolicy.canConfirm(it, "WAITING_USER"))
            assertFalse(ManualWorkflowPolicy.canAccept(it, "SUCCEEDED", "NOT_RUN"))
        }
        listOf("PENDING", "READY", "RUNNING", "WAITING_USER").forEach {
            assertTrue(ManualWorkflowPolicy.canCancel(it))
        }
    }
}
