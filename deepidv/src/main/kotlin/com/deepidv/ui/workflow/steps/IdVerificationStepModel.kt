package com.deepidv.ui.workflow.steps

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.EmptyStepPayload
import com.deepidv.FileInput
import com.deepidv.IdVerificationSubmission
import com.deepidv.SessionUploadSlot
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.workflow.RETRYABLE_STEP_ERROR_KINDS
import com.deepidv.ui.workflow.WorkflowCopy
import com.deepidv.ui.workflow.WorkflowStepOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One of the documents a workflow can ask for, and where its images go.
 *
 * The slot is the position in the workflow, not the kind of document: which
 * document goes in it is the person's choice from whatever the workflow accepts.
 */
internal enum class DocumentSlot(
    val front: SessionUploadSlot,
    val back: SessionUploadSlot,
    val label: String,
) {
    PRIMARY(SessionUploadSlot.ID_FRONT, SessionUploadSlot.ID_BACK, "primary"),
    SECONDARY(SessionUploadSlot.SECONDARY_ID_FRONT, SessionUploadSlot.SECONDARY_ID_BACK, "secondary"),
    TERTIARY(SessionUploadSlot.TERTIARY_ID_FRONT, SessionUploadSlot.TERTIARY_ID_BACK, "tertiary"),
}

/**
 * Sequences an ID-verification step: pick and capture each document the workflow
 * asks for, take one selfie, upload the lot, submit.
 *
 * Compose-free like the capture models, and for the same reason — the ordering
 * rules and the slot arithmetic are the parts worth testing, and they run on a
 * JVM with lambdas standing in for the endpoints.
 *
 * A submission the server's checks went against is not an error: it comes back
 * as an ordinary envelope, and what happens next depends on whether the budget
 * allows another try.
 */
internal class IdVerificationStepModel(
    private val scope: CoroutineScope,
    private val requirements: StepRequirements.IdVerification,
    initialAttemptsRemaining: Int?,
    private val upload: suspend (Map<SessionUploadSlot, FileInput>) -> Map<SessionUploadSlot, String>,
    private val submit: suspend (IdVerificationSubmission) -> StepSubmissionResult<EmptyStepPayload>,
    private val onCompleted: (WorkflowStepOutcome) -> Unit,
    private val onFailed: (DeepIDVException) -> Unit,
) {

    /** Where the step currently is. */
    sealed interface Phase {
        /** Nothing has been asked for yet. */
        data object Preparing : Phase

        /** Choosing which document goes in [slot]. */
        data class SelectingType(val slot: DocumentSlot) : Phase

        /** Photographing the chosen document. */
        data class CapturingDocument(
            val slot: DocumentSlot,
            val documentType: DocumentType,
            val captureMode: CaptureMode,
        ) : Phase

        /** Taking the selfie. */
        data object CapturingSelfie : Phase

        /** Images are away and the step is being submitted. */
        data object Submitting : Phase

        /** The attempt did not land, and there is budget for another. */
        data class Retry(val message: String, val attemptsRemaining: Int?) : Phase

        /** The step has reported; nothing further will happen. */
        data object Finished : Phase
    }

    /** The documents this workflow asks for, in the order they are collected. */
    val slots: List<DocumentSlot> = buildList {
        add(DocumentSlot.PRIMARY)
        if (requirements.document.requireSecondaryId) add(DocumentSlot.SECONDARY)
        if (requirements.document.requireTertiaryId) add(DocumentSlot.TERTIARY)
    }

    /** The documents a person may choose between, in the workflow's own order. */
    val documentTypeOptions: List<WorkflowDocumentTypeOption> =
        WorkflowDocumentTypeOption.options(requirements.document.validIdTypes)

    private val _phase = MutableStateFlow<Phase>(Phase.Preparing)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    /**
     * The values that have nothing worth photographing on the reverse.
     *
     * Normalised on both sides of the comparison, because the list and the chosen
     * value are two independent strings from the same catalogue and only one of
     * them has to be spelled differently for a back capture to be wrongly asked
     * for — or wrongly skipped.
     */
    private val frontOnlyValues: Set<String> = requirements.document.frontOnlyDocumentTypes
        .mapTo(mutableSetOf()) { WorkflowDocumentTypeOption.normalized(it) }

    private val chosen = mutableMapOf<DocumentSlot, WorkflowDocumentTypeOption>()
    private val captures = linkedMapOf<SessionUploadSlot, FileInput>()

    private var attemptsRemaining: Int? = initialAttemptsRemaining
    private var attempts = 0
    private var hasFinished = false
    private var job: Job? = null

    /** Asks for the first document, or gives up if there is none it can capture. */
    fun start() {
        if (hasFinished || _phase.value != Phase.Preparing) return
        if (documentTypeOptions.isEmpty()) {
            // Every accepted value was one with no capture UI behind it. Nothing
            // the person does from here could produce a submission.
            fail(
                DeepIDVException.validation(
                    "This workflow accepts no document type this SDK can capture.",
                ),
            )
            return
        }
        _phase.value = Phase.SelectingType(slots.first())
    }

    /** Records the choice for the current slot and opens the camera. */
    fun selectType(documentType: DocumentType) {
        val selecting = _phase.value as? Phase.SelectingType ?: return
        val option = documentTypeOptions.firstOrNull { it.documentType == documentType } ?: return
        chosen[selecting.slot] = option

        val frontOnly = WorkflowDocumentTypeOption.normalized(option.wireValue) in frontOnlyValues
        _phase.value = Phase.CapturingDocument(
            slot = selecting.slot,
            documentType = documentType,
            captureMode = if (frontOnly) CaptureMode.FRONT_ONLY else CaptureMode.FRONT_AND_BACK,
        )
    }

    /** Stores the document's images and moves to the next slot, or the selfie. */
    fun documentCaptured(front: FileInput, back: FileInput?) {
        val capturing = _phase.value as? Phase.CapturingDocument ?: return

        // The capture surface is told how many sides to collect, so a mismatch
        // here means the two have drifted apart — and submitting a set of images
        // that does not match the document type would fail server-side anyway.
        val wantsBack = capturing.captureMode == CaptureMode.FRONT_AND_BACK
        if (wantsBack != (back != null)) {
            fail(
                DeepIDVException.validation(
                    "Document capture returned ${if (back == null) "no" else "an unexpected"} " +
                        "back image for '${capturing.documentType.name}'.",
                ),
            )
            return
        }

        captures[capturing.slot.front] = front
        back?.let { captures[capturing.slot.back] = it }

        val next = slots.getOrNull(slots.indexOf(capturing.slot) + 1)
        _phase.value = if (next != null) Phase.SelectingType(next) else Phase.CapturingSelfie
    }

    /** Ends the step with whatever went wrong during document capture. */
    fun documentFailed(error: Throwable) {
        if (_phase.value !is Phase.CapturingDocument) return
        fail(asDeepIDVException(error))
    }

    /** Stores the selfie and submits everything collected so far. */
    fun selfieCaptured(selfie: FileInput) {
        if (_phase.value != Phase.CapturingSelfie) return
        captures[SessionUploadSlot.SELFIE_FRONT] = selfie
        submitAttempt()
    }

    /** Ends the step with whatever went wrong during selfie capture. */
    fun selfieFailed(error: Throwable) {
        if (_phase.value != Phase.CapturingSelfie) return
        fail(asDeepIDVException(error))
    }

    /**
     * Starts over from the first document.
     *
     * Everything captured is dropped rather than reused. The server records the
     * uploads when a step is submitted, so a second attempt means fresh photos,
     * fresh signed URLs and fresh keys — there is nothing from the last attempt
     * worth carrying forward.
     */
    fun retry() {
        if (hasFinished || _phase.value !is Phase.Retry) return
        chosen.clear()
        captures.clear()
        _phase.value = Phase.SelectingType(slots.first())
    }

    /** Ends the step as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        job?.cancel()
        job = null
        fail(DeepIDVException.cancelled("Identity verification was cancelled."))
    }

    private fun submitAttempt() {
        _phase.value = Phase.Submitting
        job = scope.launch {
            val result = try {
                val keys = upload(captures.toMap())
                submit(submission(keys))
            } catch (e: DeepIDVException) {
                handleError(e)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleError(asDeepIDVException(e))
                return@launch
            }

            attempts += 1
            attemptsRemaining = result.attemptsRemaining
            val outcome = WorkflowStepOutcome.from(result, attempts = attempts)

            when {
                result.stepStatus == WorkflowStepStatus.COMPLETED || outcome.isTerminalRun ->
                    settle(outcome)

                outcome.canRetry -> _phase.value = Phase.Retry(
                    message = WorkflowCopy.STEP_RETRY,
                    attemptsRemaining = result.attemptsRemaining,
                )

                // A step that failed with no budget left is the run's outcome, not
                // an error: the server has decided, and the orchestrator is the one
                // that reports what that decision was.
                else -> settle(outcome)
            }
        }
    }

    private fun submission(keys: Map<SessionUploadSlot, String>): IdVerificationSubmission =
        IdVerificationSubmission(
            documentType = chosen.getValue(DocumentSlot.PRIMARY).wireValue,
            secondaryDocumentType = chosen[DocumentSlot.SECONDARY]?.wireValue,
            tertiaryDocumentType = chosen[DocumentSlot.TERTIARY]?.wireValue,
            uploads = keys,
        )

    /** Offers another go at what another go could fix, and reports the rest. */
    private fun handleError(error: DeepIDVException) {
        val remaining = attemptsRemaining
        if (error.kind in RETRYABLE_STEP_ERROR_KINDS && (remaining == null || remaining > 0)) {
            _phase.value = Phase.Retry(message = WorkflowCopy.STEP_RETRY, attemptsRemaining = remaining)
        } else {
            fail(error)
        }
    }

    private fun settle(outcome: WorkflowStepOutcome) {
        if (hasFinished) return
        hasFinished = true
        _phase.value = Phase.Finished
        onCompleted(outcome)
    }

    private fun fail(error: DeepIDVException) {
        if (hasFinished) return
        hasFinished = true
        _phase.value = Phase.Finished
        onFailed(error)
    }

    /**
     * Everything the orchestrator sees is a [DeepIDVException], so a capture
     * surface that somehow reported something else is wrapped rather than passed
     * through and breaking that promise.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException = error as? DeepIDVException
        ?: DeepIDVException.captureFailed("Identity verification failed.", error)
}
