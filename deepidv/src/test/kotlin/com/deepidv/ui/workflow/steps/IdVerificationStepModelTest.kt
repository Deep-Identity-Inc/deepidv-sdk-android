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
import com.deepidv.WorkflowDocumentSlot
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepStatus
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.ui.workflow.StepRecorder
import com.deepidv.ui.workflow.envelope
import com.deepidv.ui.workflow.idRequirements
import com.deepidv.ui.workflow.serverFailure
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private fun image(tag: Byte) = FileInput.Bytes(byteArrayOf(tag))

/** What the model asked the endpoints for, in the order it asked. */
private class EndpointSpy {
    val uploads = mutableListOf<Map<SessionUploadSlot, FileInput>>()
    val extraFrameUploads = mutableListOf<Map<ExtraFrameSlot, FileInput>>()
    val submissions = mutableListOf<IdVerificationSubmission>()
    var keyGeneration = 0
        private set

    fun keysFor(files: Map<SessionUploadSlot, FileInput>): Map<SessionUploadSlot, String> {
        keyGeneration++
        // The slot's own wire spelling is core's business; the shape of a key is
        // the server's, so anything traceable back to its slot will do here.
        return files.keys.associateWith { slot -> "${slot.name.lowercase()}-$keyGeneration" }
    }

    fun extraKeysFor(files: Map<ExtraFrameSlot, FileInput>): Map<ExtraFrameSlot, String> =
        files.keys.associateWith { slot -> "${slot.name.lowercase()}-extra" }
}

private typealias Submit = suspend (IdVerificationSubmission) -> StepSubmissionResult<EmptyStepPayload>

/** A submit that answers with [results] in order. */
private fun answers(vararg results: StepSubmissionResult<EmptyStepPayload>): Submit {
    val queue = ArrayDeque(results.toList())
    return { queue.removeFirst() }
}

/** A step failure the server attributes to [slot], suggesting [action]. */
private fun idFailure(
    code: WorkflowFailure.Code,
    action: WorkflowFailure.UserAction,
    slot: WorkflowDocumentSlot? = null,
): WorkflowFailure = WorkflowFailure(
    code = code,
    category = WorkflowFailure.Category.OTHER,
    userAction = action,
    isRetryable = true,
    slot = slot,
    message = "server text",
)

/** An attempt that did not pass and can be tried again. */
private fun retryable(failure: WorkflowFailure, attemptsRemaining: Int? = 1) = envelope(
    EmptyStepPayload,
    stepStatus = WorkflowStepStatus.IN_PROGRESS,
    currentStep = 0,
    attemptsRemaining = attemptsRemaining,
    failure = failure,
)

private val completed = envelope(EmptyStepPayload)

private class Policy(
    override val sendsClassifierFields: Boolean,
    override val sendsExtraFrames: Boolean,
) : ClassifierFieldsPolicy

class IdVerificationStepModelTest {

    private fun TestScope.model(
        recorder: StepRecorder,
        spy: EndpointSpy = EndpointSpy(),
        requirements: StepRequirements.IdVerification = idRequirements(),
        upload: (suspend (Map<SessionUploadSlot, FileInput>) -> Map<SessionUploadSlot, String>)? = null,
        uploadExtraFrames: (suspend (Map<ExtraFrameSlot, FileInput>) -> Map<ExtraFrameSlot, String>)? = null,
        classifierFields: ClassifierFieldsPolicy? = null,
        submit: Submit = { envelope(EmptyStepPayload) },
    ) = IdVerificationStepModel(
        scope = this,
        requirements = requirements,
        upload = { files ->
            spy.uploads += files
            upload?.invoke(files) ?: spy.keysFor(files)
        },
        uploadExtraFrames = { files ->
            spy.extraFrameUploads += files
            uploadExtraFrames?.invoke(files) ?: spy.extraKeysFor(files)
        },
        submit = { submission ->
            spy.submissions += submission
            submit(submission)
        },
        classifierFields = classifierFields,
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
    fun `a failed attempt with budget left offers another go at the failing document`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val model = model(
            recorder,
            spy,
            submit = answers(
                envelope(
                    EmptyStepPayload,
                    stepStatus = WorkflowStepStatus.IN_PROGRESS,
                    currentStep = 0,
                    attemptsRemaining = 2,
                    failure = serverFailure(isRetryable = true),
                ),
                completed,
            ),
        )
        completeOnce(model)
        advanceUntilIdle()

        assertEquals(
            IdVerificationStepModel.Phase.Retry(serverFailure(isRetryable = true), 2),
            model.phase.value,
        )
        assertEquals(0, recorder.count)

        // The failure is a retake of the primary document: its type is kept and
        // the camera opens straight away.
        model.retry()
        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.PRIMARY,
                DocumentType.PASSPORT,
                CaptureMode.FRONT_ONLY,
            ),
            model.phase.value,
        )

        model.documentCaptured(image(1), back = null)
        model.selfieCaptured(image(2))
        advanceUntilIdle()

        // A retaken document is a fresh upload: fresh images, fresh keys.
        assertEquals(2, spy.uploads.size)
        assertEquals("id_front-2", spy.submissions[1].uploads[SessionUploadSlot.ID_FRONT])
        assertEquals(2, recorder.outcome().attempts)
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

    @Test
    fun `a step that has reported holds none of the applicant's images`() = runTest {
        // Completed.
        val completedStep = model(StepRecorder())
        completeOnce(completedStep)
        advanceUntilIdle()
        assertEquals(IdVerificationStepModel.Phase.Finished, completedStep.phase.value)
        assertFalse(completedStep.holdsCaptures)

        // Cancelled once a document was captured.
        val cancelled = model(StepRecorder())
        cancelled.start()
        cancelled.selectType(DocumentType.PASSPORT)
        cancelled.frontCaptured(FrontCaptureReport(classification = null, extraFrames = listOf(image(9))), DocumentSlot.PRIMARY)
        cancelled.documentCaptured(image(1), back = null)
        assertTrue(cancelled.holdsCaptures)
        cancelled.cancel()
        assertFalse(cancelled.holdsCaptures)

        // Ended by an upload error.
        val failed = model(StepRecorder(), upload = { throw DeepIDVException.network("offline") })
        completeOnce(failed)
        advanceUntilIdle()
        assertEquals(IdVerificationStepModel.Phase.Finished, failed.phase.value)
        assertFalse(failed.holdsCaptures)
    }

    // MARK: targeted retry

    @Test
    fun `a selfie failure retakes only the selfie and reuses the document keys`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val failure = idFailure(WorkflowFailure.Code.SELFIE_FACE_NOT_DETECTED, WorkflowFailure.UserAction.RETAKE_SELFIE)
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            submit = answers(retryable(failure), completed),
        )

        runFirstAttempt(model)
        assertEquals(IdVerificationStepModel.Phase.Retry(failure, 1), model.phase.value)

        model.retry()
        assertEquals(IdVerificationStepModel.Phase.CapturingSelfie, model.phase.value)
        assertEquals("drivers-license", model.selectedWireType(DocumentSlot.PRIMARY))

        model.selfieCaptured(image(9))
        advanceUntilIdle()

        assertEquals(
            listOf(
                setOf(SessionUploadSlot.ID_FRONT, SessionUploadSlot.ID_BACK, SessionUploadSlot.SELFIE_FRONT),
                setOf(SessionUploadSlot.SELFIE_FRONT),
            ),
            spy.uploads.map { it.keys },
        )
        assertEquals(2, spy.submissions.size)
        val first = spy.submissions[0]
        val resubmission = spy.submissions[1]
        assertEquals("drivers-license", resubmission.documentType)
        assertEquals(first.uploads[SessionUploadSlot.ID_FRONT], resubmission.uploads[SessionUploadSlot.ID_FRONT])
        assertEquals(first.uploads[SessionUploadSlot.ID_BACK], resubmission.uploads[SessionUploadSlot.ID_BACK])
        assertEquals("selfie_front-2", resubmission.uploads[SessionUploadSlot.SELFIE_FRONT])
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `consecutive selfie failures keep reusing the document keys`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val failure = idFailure(WorkflowFailure.Code.SELFIE_MULTIPLE_FACES, WorkflowFailure.UserAction.RETAKE_SELFIE)
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            submit = answers(
                retryable(failure, attemptsRemaining = null),
                retryable(failure, attemptsRemaining = null),
                completed,
            ),
        )

        runFirstAttempt(model)
        model.retry()
        model.selfieCaptured(image(8))
        advanceUntilIdle()
        model.retry()
        assertEquals(IdVerificationStepModel.Phase.CapturingSelfie, model.phase.value)
        model.selfieCaptured(image(9))
        advanceUntilIdle()

        assertEquals(
            listOf(
                setOf(SessionUploadSlot.ID_FRONT, SessionUploadSlot.ID_BACK, SessionUploadSlot.SELFIE_FRONT),
                setOf(SessionUploadSlot.SELFIE_FRONT),
                setOf(SessionUploadSlot.SELFIE_FRONT),
            ),
            spy.uploads.map { it.keys },
        )
        assertEquals("id_front-1", spy.submissions.last().uploads[SessionUploadSlot.ID_FRONT])
        assertEquals(3, recorder.outcome().attempts)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `a different-document failure returns to type selection for the failing slot`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val failure = idFailure(
            WorkflowFailure.Code.DOCUMENT_TYPE_NOT_ACCEPTED,
            WorkflowFailure.UserAction.USE_DIFFERENT_DOCUMENT,
            WorkflowDocumentSlot.SECONDARY,
        )
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(
                validIdTypes = listOf("passport", "drivers-license", "national-id"),
                requireSecondaryId = true,
            ),
            submit = answers(retryable(failure), completed),
        )

        runFirstAttempt(model, secondary = true)
        model.retry()

        assertEquals(IdVerificationStepModel.Phase.SelectingType(DocumentSlot.SECONDARY), model.phase.value)
        assertEquals("drivers-license", model.selectedWireType(DocumentSlot.PRIMARY))
        assertNull(model.selectedWireType(DocumentSlot.SECONDARY))

        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(image(5), back = image(6))
        assertEquals(IdVerificationStepModel.Phase.CapturingSelfie, model.phase.value)
        model.selfieCaptured(image(7))
        advanceUntilIdle()

        // A changed document is a fresh upload of everything.
        assertEquals(
            setOf(
                SessionUploadSlot.ID_FRONT,
                SessionUploadSlot.ID_BACK,
                SessionUploadSlot.SECONDARY_ID_FRONT,
                SessionUploadSlot.SECONDARY_ID_BACK,
                SessionUploadSlot.SELFIE_FRONT,
            ),
            spy.uploads[1].keys,
        )
        assertEquals("drivers-license", spy.submissions.last().documentType)
        assertEquals("national-id", spy.submissions.last().secondaryDocumentType)
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
    }

    @Test
    fun `a different-document failure without a slot returns to the primary picker`() = runTest {
        val failure = idFailure(
            WorkflowFailure.Code.DOCUMENT_TYPE_NOT_ACCEPTED,
            WorkflowFailure.UserAction.USE_DIFFERENT_DOCUMENT,
        )
        val model = model(
            StepRecorder(),
            requirements = idRequirements(requireSecondaryId = true),
            submit = answers(retryable(failure)),
        )

        runFirstAttempt(model, secondary = true)
        model.retry()

        assertEquals(IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY), model.phase.value)
        assertNull(model.selectedWireType(DocumentSlot.PRIMARY))
        assertNull(model.selectedWireType(DocumentSlot.SECONDARY))
    }

    @Test
    fun `a retake-document failure recaptures the failing slot with the same type`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val failure = idFailure(
            WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
            WorkflowFailure.UserAction.RETAKE_DOCUMENT,
            WorkflowDocumentSlot.SECONDARY,
        )
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(requireSecondaryId = true),
            submit = answers(retryable(failure), completed),
        )

        runFirstAttempt(model, secondary = true)
        model.retry()

        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.SECONDARY,
                DocumentType.PASSPORT,
                CaptureMode.FRONT_ONLY,
            ),
            model.phase.value,
        )
        assertEquals("drivers-license", model.selectedWireType(DocumentSlot.PRIMARY))
        assertEquals("passport", model.selectedWireType(DocumentSlot.SECONDARY))

        model.documentCaptured(image(5), back = null)
        assertEquals(IdVerificationStepModel.Phase.CapturingSelfie, model.phase.value)
        model.selfieCaptured(image(6))
        advanceUntilIdle()

        assertEquals(
            setOf(
                SessionUploadSlot.ID_FRONT,
                SessionUploadSlot.ID_BACK,
                SessionUploadSlot.SECONDARY_ID_FRONT,
                SessionUploadSlot.SELFIE_FRONT,
            ),
            spy.uploads[1].keys,
        )
        assertEquals("passport", spy.submissions.last().secondaryDocumentType)
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
    }

    @Test
    fun `a retake-document failure without a slot recaptures from the primary keeping types`() = runTest {
        val failure = idFailure(WorkflowFailure.Code.ID_FACE_NOT_DETECTED, WorkflowFailure.UserAction.RETAKE_DOCUMENT)
        val model = model(
            StepRecorder(),
            requirements = idRequirements(requireSecondaryId = true),
            submit = answers(retryable(failure)),
        )

        runFirstAttempt(model, secondary = true)
        model.retry()

        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.PRIMARY,
                DocumentType.DRIVERS_LICENSE,
                CaptureMode.FRONT_AND_BACK,
            ),
            model.phase.value,
        )

        // The secondary keeps its type, so it goes straight back to capture.
        model.documentCaptured(image(5), back = image(6))
        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.SECONDARY,
                DocumentType.PASSPORT,
                CaptureMode.FRONT_ONLY,
            ),
            model.phase.value,
        )
    }

    @Test
    fun `a failure without a targeted action restarts from type selection`() = runTest {
        listOf(
            WorkflowFailure.UserAction.RETRY_STEP,
            WorkflowFailure.UserAction.RETRY_LIVENESS,
            WorkflowFailure.UserAction.NONE,
        ).forEach { action ->
            // Two types, so there is a choice to go back to (one type skips the picker).
            val model = model(
                StepRecorder(),
                requirements = idRequirements(validIdTypes = listOf("drivers-license", "passport")),
                submit = answers(retryable(idFailure(WorkflowFailure.Code.UNKNOWN, action))),
            )

            runFirstAttempt(model)
            model.retry()

            assertEquals(
                IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY),
                model.phase.value,
                "after $action",
            )
            assertNull(model.selectedWireType(DocumentSlot.PRIMARY), "after $action")
        }
    }

    @Test
    fun `a failure naming a document this step does not collect targets the primary`() = runTest {
        val failure = idFailure(
            WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
            WorkflowFailure.UserAction.RETAKE_DOCUMENT,
            WorkflowDocumentSlot.TERTIARY,
        )
        val model = model(StepRecorder(), submit = answers(retryable(failure)))

        runFirstAttempt(model)
        model.retry()

        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.PRIMARY,
                DocumentType.DRIVERS_LICENSE,
                CaptureMode.FRONT_AND_BACK,
            ),
            model.phase.value,
        )
    }

    // MARK: opening

    @Test
    fun `the id step always opens on type selection`() = runTest {
        // A resumed step is built from scratch: whatever the session's last
        // attempt was, there is no retry screen to reopen.
        val spy = EndpointSpy()
        val model = model(StepRecorder(), spy)

        model.start()

        assertEquals(IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY), model.phase.value)
        assertTrue(spy.uploads.isEmpty())
    }

    @Test
    fun `one allowed type skips the picker`() = runTest {
        val model = model(StepRecorder(), requirements = idRequirements(validIdTypes = listOf("drivers-license")))

        model.start()

        assertEquals(
            IdVerificationStepModel.Phase.CapturingDocument(
                DocumentSlot.PRIMARY,
                DocumentType.DRIVERS_LICENSE,
                CaptureMode.FRONT_AND_BACK,
            ),
            model.phase.value,
        )
    }

    @Test
    fun `several allowed types still ask`() = runTest {
        val model = model(
            StepRecorder(),
            requirements = idRequirements(validIdTypes = listOf("passport", "drivers-license")),
        )

        model.start()

        assertEquals(IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY), model.phase.value)
    }

    // MARK: errors

    @Test
    fun `an upload or submit error ends the step for the run's error screen`() = runTest {
        val recorder = StepRecorder()
        val offline = DeepIDVException.network("offline")
        val model = model(recorder, upload = { throw offline })
        val seen = mutableListOf<IdVerificationStepModel.Phase>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.phase.toList(seen) }

        completeOnce(model)
        advanceUntilIdle()

        assertSame(offline, recorder.failure())
        assertEquals(1, recorder.count)
        assertEquals(IdVerificationStepModel.Phase.Finished, model.phase.value)
        assertTrue(seen.none { it is IdVerificationStepModel.Phase.Retry }, "seen: $seen")
    }

    // MARK: classifier fields

    @Test
    fun `a selfie-only retry resubmits the extra-frame keys it already has`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val failure = idFailure(WorkflowFailure.Code.SELFIE_FACE_NOT_DETECTED, WorkflowFailure.UserAction.RETAKE_SELFIE)
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            classifierFields = Policy(sendsClassifierFields = true, sendsExtraFrames = true),
            submit = answers(retryable(failure), completed),
        )

        model.start()
        model.frontCaptured(FrontCaptureReport(null, listOf(image(7), image(8))), DocumentSlot.PRIMARY)
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertEquals(
            setOf(ExtraFrameSlot.ID_FRONT_1, ExtraFrameSlot.ID_FRONT_2),
            spy.extraFrameUploads.single().keys,
        )
        val firstExtraKeys = spy.submissions[0].extraFrameUploads
        assertEquals(setOf(ExtraFrameSlot.ID_FRONT_1, ExtraFrameSlot.ID_FRONT_2), firstExtraKeys.keys)

        model.retry()
        model.selfieCaptured(image(9))
        advanceUntilIdle()

        assertEquals(1, spy.extraFrameUploads.size)
        assertEquals(firstExtraKeys, spy.submissions[1].extraFrameUploads)
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
    }

    @Test
    fun `extra frames that fail to upload never fail the step`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            uploadExtraFrames = { throw DeepIDVException.network("offline") },
            classifierFields = Policy(sendsClassifierFields = true, sendsExtraFrames = true),
        )

        model.start()
        model.frontCaptured(FrontCaptureReport(null, listOf(image(7))), DocumentSlot.PRIMARY)
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertEquals(1, spy.extraFrameUploads.size)
        assertTrue(spy.submissions.single().extraFrameUploads.isEmpty())
        assertEquals(WorkflowStepStatus.COMPLETED, recorder.outcome().stepStatus)
    }

    // Phase 3 Task 4 deferred: anything but a DeepIDVException from the upload or
    // the submit fails the step as NETWORK, with iOS's message and the cause kept.
    @Test
    fun `an untyped upload failure is reported as a network error with its cause`() = runTest {
        val recorder = StepRecorder()
        val cause = IOException("socket closed")
        val model = model(
            recorder,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            upload = { throw cause },
        )

        model.start()
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.failure().kind)
        assertEquals("Identity verification failed unexpectedly.", recorder.failure().message)
        assertSame(cause, recorder.failure().cause)
    }

    @Test
    fun `an untyped submit failure is reported as a network error with its cause`() = runTest {
        val recorder = StepRecorder()
        val cause = IllegalStateException("decoder bug")
        val model = model(
            recorder,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            submit = { throw cause },
        )

        model.start()
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.failure().kind)
        assertEquals("Identity verification failed unexpectedly.", recorder.failure().message)
        assertSame(cause, recorder.failure().cause)
    }

    // Final review M7: only exceptions count as a failed upload; an Error (a bug,
    // memory running out) is not swallowed as "no extra frames".
    @Test
    fun `an error uploading extra frames is not taken for a failed upload`() = runTest {
        val recorder = StepRecorder()
        val spy = EndpointSpy()
        val model = model(
            recorder,
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            uploadExtraFrames = { throw AssertionError("bug") },
            classifierFields = Policy(sendsClassifierFields = true, sendsExtraFrames = true),
        )

        model.start()
        model.frontCaptured(FrontCaptureReport(null, listOf(image(7))), DocumentSlot.PRIMARY)
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertTrue(spy.submissions.isEmpty(), "nothing was submitted")
        assertNull(recorder.completed)
        assertTrue(recorder.failure().cause is AssertionError)
    }

    @Test
    fun `classifier fields are left out unless the policy sends them`() = runTest {
        val spy = EndpointSpy()
        val model = model(
            StepRecorder(),
            spy,
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            classifierFields = null,
        )

        model.start()
        model.frontCaptured(FrontCaptureReport(null, listOf(image(7))), DocumentSlot.PRIMARY)
        model.documentCaptured(image(1), back = image(2))
        model.selfieCaptured(image(4))
        advanceUntilIdle()

        assertTrue(spy.extraFrameUploads.isEmpty())
        assertNull(spy.submissions.single().captureClassification)
        assertTrue(spy.submissions.single().extraFrameUploads.isEmpty())
    }

    // MARK: submitting screen and back

    @Test
    fun `the submitting screen shows the primary front and the selfie`() = runTest {
        val held = CompletableDeferred<StepSubmissionResult<EmptyStepPayload>>()
        val model = model(
            StepRecorder(),
            requirements = idRequirements(validIdTypes = listOf("drivers-license")),
            submit = { held.await() },
        )
        val front = image(1)
        val selfie = image(4)

        model.start()
        model.documentCaptured(front, back = image(2))
        model.selfieCaptured(selfie)
        advanceUntilIdle()

        assertEquals(IdVerificationStepModel.Phase.Submitting, model.phase.value)
        assertSame(front, model.submittedPhotos.document)
        assertSame(selfie, model.submittedPhotos.selfie)
        assertEquals(SubmittedPhotos(front, selfie), model.submittedPhotos)
        held.complete(completed)
    }

    @Test
    fun `back while submitting is swallowed`() {
        assertEquals(StepBack.SWALLOW, IdVerificationStepModel.Phase.Submitting.back())
        assertEquals(StepBack.CANCEL, IdVerificationStepModel.Phase.SelectingType(DocumentSlot.PRIMARY).back())
        assertEquals(StepBack.NOT_OURS, IdVerificationStepModel.Phase.CapturingSelfie.back())
    }

    /** A driver's licence primary (plus a passport secondary when required) and a selfie, to the first outcome. */
    private fun TestScope.runFirstAttempt(model: IdVerificationStepModel, secondary: Boolean = false) {
        model.start()
        model.selectType(DocumentType.DRIVERS_LICENSE)
        model.documentCaptured(image(1), back = image(2))
        if (secondary) {
            model.selectType(DocumentType.PASSPORT)
            model.documentCaptured(image(3), back = null)
        }
        model.selfieCaptured(image(4))
        advanceUntilIdle()
    }

    /** Drives one whole attempt: pick, capture, selfie. */
    private fun completeOnce(model: IdVerificationStepModel, alreadyStarted: Boolean = false) {
        if (!alreadyStarted) model.start()
        model.selectType(DocumentType.PASSPORT)
        model.documentCaptured(image(1), back = null)
        model.selfieCaptured(image(2))
    }
}
