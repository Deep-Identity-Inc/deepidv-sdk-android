package com.deepidv.ui.workflow

import com.deepidv.DeepIDVException
import com.deepidv.DocumentCamera
import com.deepidv.R
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowUser
import com.deepidv.ui.components.icons.DeepIDVIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class WorkflowScreenSpecTest {

    @Test
    fun `each source makes its own entry call`() = runTest {
        val calls = mutableListOf<String>()
        val create: suspend (String, WorkflowUser, Int?) -> WorkflowSession = { id, _, hours ->
            calls += "create:$id:$hours"
            session()
        }
        val start: suspend (String) -> WorkflowExecutionState = { calls += "start:$it"; state() }
        val resume: suspend (String) -> WorkflowExecutionState = { calls += "resume:$it"; state() }
        val user = WorkflowUser(firstName = "Ada", lastName = "Lovelace", email = "ada@example.com")

        assertIs<WorkflowFlowModel.Entry.Created>(WorkflowSessionSource.Create("wf", user, 24).entry(create, start, resume)())
        assertIs<WorkflowFlowModel.Entry.Started>(WorkflowSessionSource.Existing("s1").entry(create, start, resume)())
        assertIs<WorkflowFlowModel.Entry.Resumed>(WorkflowSessionSource.Resume("s2").entry(create, start, resume)())
        assertEquals(listOf("create:wf:24", "start:s1", "resume:s2"), calls)
    }

    @Test
    fun `building the entry makes no call until it runs`() = runTest {
        val calls = mutableListOf<String>()
        val entry = WorkflowSessionSource.Existing("s1").entry(
            create = { _, _, _ -> calls += "create"; session() },
            start = { calls += "start"; state() },
            resume = { calls += "resume"; state() },
        )
        assertEquals(emptyList(), calls)
        entry()
        assertEquals(listOf("start"), calls)
    }

    @Test
    fun `the screen's camera beats the config's`() {
        assertEquals(DocumentCamera.BACK, resolveDocumentCamera(DocumentCamera.BACK, DocumentCamera.FRONT))
        assertEquals(DocumentCamera.FRONT, resolveDocumentCamera(null, DocumentCamera.FRONT))
    }

    @Test
    fun `each wait has its own title and icon`() {
        assertEquals(
            ProgressSpec(R.string.deepidv_preparing_your_verification, DeepIDVIcons.Security),
            progressSpec(WorkflowFlowModel.Phase.Creating),
        )
        assertEquals(
            ProgressSpec(R.string.deepidv_picking_up_where_you_left_off, DeepIDVIcons.Sync),
            progressSpec(WorkflowFlowModel.Phase.Resyncing),
        )
        assertEquals(
            ProgressSpec(R.string.deepidv_finishing_up, DeepIDVIcons.VerifiedUser),
            progressSpec(WorkflowFlowModel.Phase.Finishing),
        )
        assertNull(progressSpec(WorkflowFlowModel.Phase.Finished))
        assertNull(progressSpec(WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 0)))
    }

    @Test
    fun `a step instance is keyed by session, index and generation`() {
        val first = workflowStepKey("sess-1", WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 0))
        assertEquals("sess-1-0-0", first)
        assertNotEquals(first, workflowStepKey("sess-1", WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 1)))
        assertNotEquals(first, workflowStepKey("sess-1", WorkflowFlowModel.Phase.RunningStep(index = 1, generation = 0)))
    }

    @Test
    fun `back does what each phase's exit does`() {
        val error = DeepIDVException.authentication("revoked", apiKey = "k")
        // An error screen's back reports the error, like its Close.
        assertEquals(WorkflowBack.DISMISS_FAILURE, workflowBack(WorkflowFlowModel.Phase.Failed(error)))
        assertEquals(WorkflowBack.DISMISS_STEP_ERROR, workflowBack(WorkflowFlowModel.Phase.StepError(error)))
        // A wait is backed out of as a cancellation.
        assertEquals(WorkflowBack.CANCEL, workflowBack(WorkflowFlowModel.Phase.Creating))
        assertEquals(WorkflowBack.CANCEL, workflowBack(WorkflowFlowModel.Phase.Resyncing))
        assertEquals(WorkflowBack.CANCEL, workflowBack(WorkflowFlowModel.Phase.Finishing))
        // The thank-you screen's back closes it, reporting the run it holds.
        assertEquals(WorkflowBack.DISMISS_COMPLETION, workflowBack(WorkflowFlowModel.Phase.Complete(runResult())))
        // A step owns its back; once finished, the host does.
        assertEquals(WorkflowBack.NOT_OURS, workflowBack(WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 1)))
        assertEquals(WorkflowBack.NOT_OURS, workflowBack(WorkflowFlowModel.Phase.Finished))
    }

    private fun runResult() = WorkflowRunResult(
        sessionId = "sess-1",
        sessionStatus = SessionStatus.SUBMITTED,
        sessionProgress = SessionProgress.COMPLETED,
        steps = emptyList(),
        sessionFailure = null,
    )
}
