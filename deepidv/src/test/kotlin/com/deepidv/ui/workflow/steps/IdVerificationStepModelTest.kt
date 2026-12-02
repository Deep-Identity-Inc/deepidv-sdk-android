package com.deepidv.ui.workflow.steps

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.EmptyStepPayload
import com.deepidv.FileInput
import com.deepidv.IdVerificationSubmission
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.SessionUploadSlot
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.workflow.StepRecorder
import com.deepidv.ui.workflow.WorkflowCopy
import com.deepidv.ui.workflow.envelope
import com.deepidv.ui.workflow.idRequirements
import com.deepidv.ui.workflow.serverFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private fun image(tag: Byte) = FileInput.Bytes(byteArrayOf(tag))

/** What the model asked the endpoints for, in the order it asked. */
private class EndpointSpy {
    val uploads = mutableListOf<Map<SessionUploadSlot, FileInput>>()
    val submissions = mutableListOf<IdVerificationSubmission>()
    var keyGeneration = 0
        private set

    fun keysFor(files: Map<SessionUploadSlot, FileInput>): Map<SessionUploadSlot, String> {
        keyGeneration++
        // The slot's own wire spelling is core's business; the shape of a key is
        // the server's, so anything traceable back to its slot will do here.
        return files.keys.associateWith { slot -> "${slot.name.lowercase()}-$keyGeneration" }
    }
}

class IdVerificationStepModelTest {

    private fun TestScope.model(
        recorder: StepRecorder,
        spy: EndpointSpy = EndpointSpy(),
        requirements: StepRequirements.IdVerification = idRequirements(),
        attemptsRemaining: Int? = 3,
        submit: suspend (IdVerificationSubmission) -> StepSubmissionResult<EmptyStepPayload> = {
            envelope(EmptyStepPayload)
        },
    ) = IdVerificationStepModel(
        scope = this,
        requirements = requirements,
        initialAttemptsRemaining = attemptsRemaining,
        upload = { files ->
            spy.uploads += files
            spy.keysFor(files)
        },
        submit = { submission ->
            spy.submissions += submission
            submit(submission)
        },
        onCompleted = recorder.onCompleted,
        onFailed = recorder.onFailed,
    )

    // MARK: slot arithmetic

    @Test
    fun `the workflow decides how many documents are collected`() = runTest {
        val recorder = StepRecorder()

        val combinations = listOf(
            idRequirements(requireSecondaryId = false, requireTertiaryId = false) to
                listOf(DocumentSlot.PRIMARY),
            idRequirements(requireSecondaryId = true, requireTertiaryId = false) to
                listOf(DocumentSlot.PRIMARY, DocumentSlot.SECONDARY),
            idRequirements(requireSecondaryId = false, requireTertiaryId = true) to
                listOf(DocumentSlot.PRIMARY, DocumentSlot.TERTIARY),
            idRequirements(requireSecondaryId = true, requireTertiaryId = true) to
                listOf(DocumentSlot.PRIMARY, DocumentSlot.SECONDARY, DocumentSlot.TERTIARY),
        )

        combinations.forEach { (requirements, expected) ->
            assertEquals(expected, model(recorder, requirements = requirements).slots)
        }
    }

    @Test
    fun `only the document types this sdk can capture are offered`() = runTest {
        val model = model(
            StepRecorder(),
            requirements = idRequirements(validIdTypes = listOf("passport", "pr-card", "id-card-us")),
        )

        assertEquals(listOf(DocumentType.PASSPORT), model.documentTypeOptions.map { it.documentType })
    }

    @Test
    fun `a workflow with nothing capturable gives up rather than opening a picker`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder, requirements = idRequirements(validIdTypes = listOf("pr-card")))

        model.start()

        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.failure().kind)
        assertEquals(IdVerificationStepModel.Phase.Finished, model.phase.value)
    }

    // MARK: capture mode

    @Test
    fun `the front-only list decides the sides, per slot`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            requirements = idRequirements(requireSecondaryId = true, frontOnlyDocumentTypes = listOf("passport")),
        )
        model.start()

        model.selectType(DocumentType.PASSPORT)
        val front = assertIs<IdVerificationStepModel.Phase.CapturingDocument>(model.phase.value)
        assertEquals(CaptureMode.FRONT_ONLY, front.captureMode)
        assertEquals(DocumentSlot.PRIMARY, front.slot)

        model.documentCaptured(image(1), back = null)
        model.selectType(DocumentType.ID_CARD)
        val second = assertIs<IdVerificationStepModel.Phase.CapturingDocument>(model.phase.value)
        assertEquals(CaptureMode.FRONT_AND_BACK, second.captureMode)
        assertEquals(DocumentSlot.SECONDARY, second.slot)
    }

    @Test
    fun `the front-only list is matched however it is spelled`() = runTest {
        val model = model(
            StepRecorder(),
            requirements = idRequirements(
                validIdTypes = listOf("drivers_license"),
                frontOnlyDocumentTypes = listOf("  Drivers_License "),
            ),
        )
        model.start()

        model.selectType(DocumentType.DRIVERS_LICENSE)

        val capturing = assertIs<IdVerificationStepModel.Phase.CapturingDocument>(model.phase.value)
        assertEquals(CaptureMode.FRONT_ONLY, capturing.captureMode)
    }

    @Test
    fun `a capture whose sides disagree with the mode is refused`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        model.selectType(DocumentType.PASSPORT)

        model.documentCaptured(image(1), back = image(2))

        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.failure().kind)
    }

    // MARK: upload and submit

    @Test
    fun `every captured side is uploaded into its own slot and echoed at submit`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(requireSecondaryId = true, requireTertiaryId = true),
        )
        model.start()

        model.selectType(DocumentType.PASSPORT)
        model.documentCaptured(image(1), back = null)
        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(image(2), back = image(3))
        model.selectType(DocumentType.DRIVERS_LICENSE)
        model.documentCaptured(image(4), back = image(5))
        assertEquals(IdVerificationStepModel.Phase.CapturingSelfie, model.phase.value)

        model.selfieCaptured(image(6))
        advanceUntilIdle()

        assertEquals(
            setOf(
                SessionUploadSlot.ID_FRONT,
                SessionUploadSlot.SECONDARY_ID_FRONT,
                SessionUploadSlot.SECONDARY_ID_BACK,
                SessionUploadSlot.TERTIARY_ID_FRONT,
                SessionUploadSlot.TERTIARY_ID_BACK,
                SessionUploadSlot.SELFIE_FRONT,
            ),
            spy.uploads.single().keys,
        )
        // A passport has no back, so no back slot is claimed for it.
        assertTrue(SessionUploadSlot.ID_BACK !in spy.uploads.single().keys)

        val submission = spy.submissions.single()
        assertEquals("passport", submission.documentType)
        assertEquals("id-card", submission.secondaryDocumentType)
        assertEquals("drivers-license", submission.tertiaryDocumentType)
        assertEquals("id_front-1", submission.uploads[SessionUploadSlot.ID_FRONT])
        assertEquals("selfie_front-1", submission.uploads[SessionUploadSlot.SELFIE_FRONT])
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
        assertEquals(1, recorder.outcome().attempts)
    }

    @Test
    fun `a single-document workflow submits no secondary or tertiary type`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        completeOnce(model(recorder, spy))
        advanceUntilIdle()

        val submission = spy.submissions.single()
        assertEquals(null, submission.secondaryDocumentType)
        assertEquals(null, submission.tertiaryDocumentType)
    }

    // MARK: retries

    @Test
    fun `a failed attempt with budget left offers another go from the first document`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val model = model(
            recorder,
            spy,
            submit = {
                envelope(
                    EmptyStepPayload,
                    stepStatus = WorkflowStepStatus.IN_PROGRESS,
                    currentStep = 0,
                    attemptsRemaining = 2,
                    failure = serverFailure(isRetryable = true),
                )
            },
        )
        completeOnce(model)
        advanceUntilIdle()

        val retry = assertIs<IdVerificationStepModel.Phase.Retry>(model.phase.value)
        // The server's own wording is for logs; the applicant only sees SDK copy.
        assertEquals(WorkflowCopy.STEP_RETRY, retry.message)
        assertEquals(2, retry.attemptsRemaining)
        assertEquals(0, recorder.count)

        model.retry()
        assertEquals(
            IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY),
            model.phase.value,
        )

        completeOnce(model, alreadyStarted = true)
        advanceUntilIdle()

        // Nothing from the last attempt is reused: fresh images, fresh keys.
        assertEquals(2, spy.uploads.size)
        assertEquals("id_front-2", spy.submissions[1].uploads[SessionUploadSlot.ID_FRONT])
    }

    @Test
    fun `a failed attempt with no budget left is the run's outcome, not an error`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            submit = {
                envelope(
                    EmptyStepPayload,
                    stepStatus = WorkflowStepStatus.FAILED,
                    currentStep = 0,
                    attemptsRemaining = 0,
                    failure = serverFailure(isRetryable = false),
                )
            },
        )
        completeOnce(model)
        advanceUntilIdle()

        val outcome = recorder.outcome()
        assertEquals(WorkflowStepStatus.FAILED, outcome.stepStatus)
        assertEquals(serverFailure(isRetryable = false), outcome.failure)
        assertEquals(0, outcome.attemptsRemaining)
    }

    @Test
    fun `a terminal envelope is reported even when the step itself did not pass`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            submit = {
                envelope(
                    EmptyStepPayload,
                    stepStatus = WorkflowStepStatus.FAILED,
                    currentStep = null,
                    attemptsRemaining = 1,
                    sessionStatus = SessionStatus.FAILED,
                    sessionProgress = SessionProgress.COMPLETED,
                )
            },
        )
        completeOnce(model)
        advanceUntilIdle()

        assertTrue(recorder.outcome().isTerminalRun)
        assertEquals(SessionStatus.FAILED, recorder.outcome().sessionStatus)
    }

    @Test
    fun `a transient failure is offered another go`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder, submit = { throw DeepIDVException.network("no route") })
        completeOnce(model)
        advanceUntilIdle()

        val retry = assertIs<IdVerificationStepModel.Phase.Retry>(model.phase.value)
        assertEquals(WorkflowCopy.STEP_RETRY, retry.message)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a failure another go could not fix ends the step`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder, submit = { throw DeepIDVException.notFound("no such session") })
        completeOnce(model)
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NOT_FOUND, recorder.failure().kind)
    }

    @Test
    fun `a transient failure with no budget left ends the step`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            attemptsRemaining = 0,
            submit = { throw DeepIDVException.network("no route") },
        )
        completeOnce(model)
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.failure().kind)
    }

    @Test
    fun `a conflict is handed straight to the orchestrator`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            submit = { throw DeepIDVException.conflict("wrong step") },
        )
        completeOnce(model)
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.failure().kind)
    }

    // MARK: cancellation

    @Test
    fun `backing out of any surface cancels the step`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()

        model.cancel()

        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `a capture failure ends the step with what went wrong`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        model.selectType(DocumentType.PASSPORT)

        model.documentFailed(DeepIDVException.captureFailed("camera died"))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.failure().kind)
    }

    @Test
    fun `nothing that arrives after the step reported changes it`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        completeOnce(model)
        advanceUntilIdle()

        model.cancel()
        model.retry()

        assertEquals(1, recorder.count)
    }

    /** Drives one whole attempt: pick, capture, selfie. */
    private fun completeOnce(model: IdVerificationStepModel, alreadyStarted: Boolean = false) {
        if (!alreadyStarted) model.start()
        model.selectType(DocumentType.PASSPORT)
        model.documentCaptured(image(1), back = null)
        model.selfieCaptured(image(2))
    }
}
