package com.deepidv.ui.workflow.steps

import androidx.annotation.StringRes
import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.EmptyStepPayload
import com.deepidv.FileInput
import com.deepidv.IdVerificationSubmission
import com.deepidv.R
import com.deepidv.SessionUploadSlot
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowDocumentSlot
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepStatus
import com.deepidv.classifier.CaptureClassificationPayload
import com.deepidv.classifier.DocumentTier
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.classifier.TierCaptureClassification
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
    /** How the slot is named to the applicant ("secondary ID"). */
    @StringRes val title: Int,
    /** The tier the classifier reports this document under. */
    val tier: DocumentTier,
    /** How the server names this slot in a step failure. */
    val workflowSlot: WorkflowDocumentSlot,
) {
    PRIMARY(
        SessionUploadSlot.ID_FRONT,
        SessionUploadSlot.ID_BACK,
        R.string.deepidv_primary_id,
        DocumentTier.PRIMARY,
        WorkflowDocumentSlot.PRIMARY,
    ),
    SECONDARY(
        SessionUploadSlot.SECONDARY_ID_FRONT,
        SessionUploadSlot.SECONDARY_ID_BACK,
        R.string.deepidv_secondary_id,
        DocumentTier.SECONDARY,
        WorkflowDocumentSlot.SECONDARY,
    ),
    TERTIARY(
        SessionUploadSlot.TERTIARY_ID_FRONT,
        SessionUploadSlot.TERTIARY_ID_BACK,
        R.string.deepidv_tertiary_id,
        DocumentTier.TERTIARY,
        WorkflowDocumentSlot.TERTIARY,
    ),
}

/**
 * What the capture surface learnt about a document's front when it was
 * photographed: the classifier's confirmed type, if any, and the extra frames
 * kept for review. Reported before the capture itself completes.
 */
internal data class FrontCaptureReport(
    val classification: TierCaptureClassification?,
    val extraFrames: List<FileInput>,
)

/**
 * Whether the document classifier's fields go with a submission. Read at each
 * submission, because the classifier's availability can change during a session.
 */
internal interface ClassifierFieldsPolicy {
    /** A classifier call succeeded in this session, so the server accepts its fields. */
    val sendsClassifierFields: Boolean

    /** The extra frames of each front are uploaded and sent too. */
    val sendsExtraFrames: Boolean
}

/** The photos shown on the submitting screen: the primary document's front and the selfie. */
internal data class SubmittedPhotos(val document: FileInput?, val selfie: FileInput?)

/**
 * Sequences an ID-verification step: pick and capture each document the workflow
 * asks for, take one selfie, upload the lot, submit. Ported from iOS
 * `IDVerificationStepFlowModel`.
 *
 * Compose-free like the capture models, and for the same reason — the ordering
 * rules and the slot arithmetic are the parts worth testing, and they run on a
 * JVM with lambdas standing in for the endpoints.
 *
 * A submission the server's checks went against is not an error: it comes back
 * as an ordinary envelope, and another try starts from whatever the failure says
 * to redo — the selfie alone, one document, or everything. An upload or submit
 * error is the run's to show, so it ends the step.
 */
internal class IdVerificationStepModel(
    private val scope: CoroutineScope,
    private val requirements: StepRequirements.IdVerification,
    private val upload: suspend (Map<SessionUploadSlot, FileInput>) -> Map<SessionUploadSlot, String>,
    private val uploadExtraFrames: suspend (Map<ExtraFrameSlot, FileInput>) -> Map<ExtraFrameSlot, String> =
        { emptyMap() },
    private val submit: suspend (IdVerificationSubmission) -> StepSubmissionResult<EmptyStepPayload>,
    private val classifierFields: ClassifierFieldsPolicy? = null,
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

        /** The attempt did not pass, and there is budget for another. */
        data class Retry(val failure: WorkflowFailure?, val attemptsRemaining: Int?) : Phase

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

    /** Whether the selfie is a single front-facing photo. */
    val faceFrontPhotoOnly: Boolean = requirements.face.faceFrontPhotoOnly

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

    private class Capture(
        val option: WorkflowDocumentTypeOption,
        val front: FileInput,
        val back: FileInput?,
        /** What the classifier confirmed on the front, if anything. */
        val classification: TierCaptureClassification?,
        val extraFrames: List<FileInput>,
    )

    private val selections = mutableMapOf<DocumentSlot, WorkflowDocumentTypeOption>()
    private val captures = mutableMapOf<DocumentSlot, Capture>()
    private var selfie: FileInput? = null

    /** The report of the front just photographed, until its capture completes. */
    private val frontReports = mutableMapOf<DocumentSlot, FrontCaptureReport>()

    /**
     * Document upload keys from the last upload, kept so a selfie-only retry can
     * resubmit them without uploading the documents again.
     */
    private var documentUploadKeys: Map<SessionUploadSlot, String> = emptyMap()

    /** Extra-frame upload keys, kept with the document keys for a selfie-only retry. */
    private var extraFrameKeys: Map<ExtraFrameSlot, String> = emptyMap()
    private var reusesDocumentUploads = false

    private var submissionAttempts = 0
    private var hasFinished = false
    private var job: Job? = null

    /** Whether any captured image is still held — never once the step has reported. */
    internal val holdsCaptures: Boolean
        get() = captures.isNotEmpty() || selfie != null || frontReports.isNotEmpty()

    /** The primary document's front and the selfie, shown while they are sent. */
    val submittedPhotos: SubmittedPhotos
        get() = SubmittedPhotos(captures[DocumentSlot.PRIMARY]?.front, selfie)

    /** The catalogue value chosen for [slot], or `null` while none is. */
    fun selectedWireType(slot: DocumentSlot): String? = selections[slot]?.wireValue

    /** Asks for the first document, or gives up if there is none it can capture. */
    fun start() {
        if (hasFinished || _phase.value != Phase.Preparing) return
        if (documentTypeOptions.isEmpty()) {
            // Every accepted value was one with no capture UI behind it. Nothing
            // the person does from here could produce a submission.
            fail(DeepIDVException.validation("This workflow does not provide a supported document type."))
            return
        }
        beginSelection(0)
    }

    /** Records the choice for the current slot and opens the camera. */
    fun selectType(documentType: DocumentType) {
        if (hasFinished) return
        val selecting = _phase.value as? Phase.SelectingType ?: return
        val option = documentTypeOptions.firstOrNull { it.documentType == documentType } ?: return
        selections[selecting.slot] = option
        _phase.value = capturePhase(selecting.slot, option)
    }

    /** The front of the document in [slot] was photographed. */
    fun frontCaptured(report: FrontCaptureReport, slot: DocumentSlot) {
        frontReports[slot] = report
    }

    /** Stores the document's images and moves to the next slot, or the selfie. */
    fun documentCaptured(front: FileInput, back: FileInput?) {
        if (hasFinished) return
        val capturing = _phase.value as? Phase.CapturingDocument ?: return
        val slot = capturing.slot
        val option = selections[slot] ?: return

        // The capture surface is told how many sides to collect, so a mismatch
        // here means the two have drifted apart — and submitting a set of images
        // that does not match the document type would fail server-side anyway.
        val wantsBack = capturing.captureMode == CaptureMode.FRONT_AND_BACK
        if (wantsBack != (back != null)) {
            fail(DeepIDVException.validation("The captured document sides do not match its requirements."))
            return
        }

        val report = frontReports.remove(slot)
        captures[slot] = Capture(
            option = option,
            front = front,
            back = back,
            classification = report?.classification,
            extraFrames = report?.extraFrames.orEmpty(),
        )

        val nextIndex = slots.indexOf(slot) + 1
        val next = slots.getOrNull(nextIndex)
        if (next == null) {
            _phase.value = Phase.CapturingSelfie
            return
        }
        // A document retake keeps the later slots' type selections, so those go
        // straight back to capture.
        val kept = selections[next]
        if (kept != null) _phase.value = capturePhase(next, kept) else beginSelection(nextIndex)
    }

    /** Ends the step with whatever went wrong during document capture. */
    fun documentFailed(error: Throwable) {
        if (_phase.value !is Phase.CapturingDocument) return
        fail(asDeepIDVException(error))
    }

    /** Stores the selfie and submits everything collected so far. */
    fun selfieCaptured(image: FileInput) {
        if (hasFinished || _phase.value != Phase.CapturingSelfie) return
        selfie = image
        submitAttempt()
    }

    /** Ends the step with whatever went wrong during selfie capture. */
    fun selfieFailed(error: Throwable) {
        if (_phase.value != Phase.CapturingSelfie) return
        fail(asDeepIDVException(error))
    }

    /**
     * Starts the next attempt from the point the failure's suggested action calls
     * for, so the applicant only redoes what failed. Anything without a targeted
     * remedy clears every capture and starts over.
     */
    fun retry() {
        if (hasFinished) return
        val failure = (_phase.value as? Phase.Retry ?: return).failure
        job?.cancel()
        job = null
        selfie = null
        reusesDocumentUploads = false

        val action = failure?.userAction
        when {
            action == WorkflowFailure.UserAction.RETAKE_SELFIE && documentUploadKeys.isNotEmpty() -> {
                // Only the selfie is captured and uploaded again; the documents
                // are resubmitted with the keys they already have.
                reusesDocumentUploads = true
                _phase.value = Phase.CapturingSelfie
            }

            action == WorkflowFailure.UserAction.USE_DIFFERENT_DOCUMENT -> {
                val index = slotIndex(failure.slot)
                slots.drop(index).forEach { slot ->
                    selections.remove(slot)
                    captures.remove(slot)
                }
                clearUploadKeys()
                beginSelection(index)
            }

            action == WorkflowFailure.UserAction.RETAKE_DOCUMENT -> {
                val index = slotIndex(failure.slot)
                val option = selections[slots[index]]
                if (option == null) {
                    restart()
                    return
                }
                slots.drop(index).forEach { captures.remove(it) }
                clearUploadKeys()
                _phase.value = capturePhase(slots[index], option)
            }

            else -> restart()
        }
    }

    /** Ends the step as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        fail(DeepIDVException.cancelled("Identity verification was cancelled."))
    }

    /** Clears every capture and returns to the first type selection. */
    private fun restart() {
        selections.clear()
        captures.clear()
        frontReports.clear()
        clearUploadKeys()
        beginSelection(0)
    }

    private fun clearUploadKeys() {
        documentUploadKeys = emptyMap()
        extraFrameKeys = emptyMap()
    }

    /**
     * Asks for the document type of the slot at [index], or, when the workflow
     * allows only one type, picks it without asking.
     */
    private fun beginSelection(index: Int) {
        _phase.value = Phase.SelectingType(slots[index])
        documentTypeOptions.singleOrNull()?.let { selectType(it.documentType) }
    }

    /**
     * The position of the document a failure is attributed to. A failure without
     * a slot, or one naming a document this step does not collect, is treated as
     * the primary document.
     */
    private fun slotIndex(slot: WorkflowDocumentSlot?): Int =
        slots.indexOfFirst { it.workflowSlot == slot }.coerceAtLeast(0)

    private fun capturePhase(slot: DocumentSlot, option: WorkflowDocumentTypeOption): Phase {
        val frontOnly = WorkflowDocumentTypeOption.normalized(option.wireValue) in frontOnlyValues
        return Phase.CapturingDocument(
            slot = slot,
            documentType = option.documentType,
            captureMode = if (frontOnly) CaptureMode.FRONT_ONLY else CaptureMode.FRONT_AND_BACK,
        )
    }

    private fun submitAttempt() {
        val selfie = selfie
        if (selfie == null || slots.any { it !in captures }) {
            fail(DeepIDVException.validation("Required identity captures are missing."))
            return
        }

        val reusedKeys = if (reusesDocumentUploads) documentUploadKeys else emptyMap()
        val reusedExtraKeys = if (reusesDocumentUploads) extraFrameKeys else emptyMap()
        val sendsClassifierFields = classifierFields?.sendsClassifierFields == true

        val extraFiles = buildMap {
            if (reusedKeys.isEmpty() && sendsClassifierFields && classifierFields.sendsExtraFrames) {
                slots.forEach { slot ->
                    captures.getValue(slot).extraFrames.forEachIndexed { offset, frame ->
                        ExtraFrameSlot.of(slot.tier, offset + 1)?.let { put(it, frame) }
                    }
                }
            }
        }
        val files = buildMap {
            put(SessionUploadSlot.SELFIE_FRONT, selfie)
            if (reusedKeys.isEmpty()) {
                slots.forEach { slot ->
                    val capture = captures.getValue(slot)
                    put(slot.front, capture.front)
                    capture.back?.let { put(slot.back, it) }
                }
            }
        }

        _phase.value = Phase.Submitting
        job = scope.launch {
            val result = try {
                val keys = reusedKeys + upload(files)
                if (hasFinished) return@launch
                documentUploadKeys = keys - SessionUploadSlot.SELFIE_FRONT

                // Extra frames are a bonus: failing to upload them never fails the step.
                val extraKeys = if (extraFiles.isEmpty()) {
                    reusedExtraKeys
                } else {
                    uploadExtraFramesOrNull(extraFiles) ?: reusedExtraKeys
                }
                if (hasFinished) return@launch
                extraFrameKeys = extraKeys

                submit(submission(keys, extraKeys, sendsClassifierFields))
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeepIDVException) {
                fail(e)
                return@launch
            } catch (e: Throwable) {
                fail(DeepIDVException.network(UNEXPECTED_FAILURE, e))
                return@launch
            }
            if (hasFinished) return@launch

            submissionAttempts += 1
            handle(WorkflowStepOutcome.from(result, attempts = submissionAttempts))
        }
    }

    private suspend fun uploadExtraFramesOrNull(
        files: Map<ExtraFrameSlot, FileInput>,
    ): Map<ExtraFrameSlot, String>? = try {
        uploadExtraFrames(files)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    /**
     * The submission for the captures in hand. The classifier validation fallback
     * (resubmitting without its fields) is core's `submitIdVerificationStep`, not
     * this model's.
     */
    private fun submission(
        keys: Map<SessionUploadSlot, String>,
        extraKeys: Map<ExtraFrameSlot, String>,
        sendsClassifierFields: Boolean,
    ): IdVerificationSubmission {
        val submission = IdVerificationSubmission(
            documentType = captures.getValue(DocumentSlot.PRIMARY).option.wireValue,
            secondaryDocumentType = captures[DocumentSlot.SECONDARY]?.option?.wireValue,
            tertiaryDocumentType = captures[DocumentSlot.TERTIARY]?.option?.wireValue,
            uploads = keys,
        )
        if (!sendsClassifierFields) return submission
        val classification = slots.fold(CaptureClassificationPayload()) { payload, slot ->
            payload.recordFront(slot.tier, captures[slot]?.classification)
        }
        return submission.withClassifierFields(classification, extraKeys)
    }

    private fun handle(outcome: WorkflowStepOutcome) {
        when {
            outcome.stepStatus == WorkflowStepStatus.COMPLETED || outcome.isTerminalRun -> settle(outcome)
            outcome.canRetry -> _phase.value = Phase.Retry(outcome.failure, outcome.attemptsRemaining)
            // A step that failed with no budget left is the run's outcome, not an
            // error: the server has decided, and the orchestrator is the one that
            // reports what that decision was.
            else -> settle(outcome)
        }
    }

    private fun settle(outcome: WorkflowStepOutcome) {
        if (hasFinished) return
        hasFinished = true
        releaseCaptures()
        _phase.value = Phase.Finished
        onCompleted(outcome)
    }

    private fun fail(error: DeepIDVException) {
        if (hasFinished) return
        hasFinished = true
        job?.cancel()
        job = null
        releaseCaptures()
        _phase.value = Phase.Finished
        onFailed(error)
    }

    /** Lets go of the applicant's images once the step has reported; nothing reads them after. */
    private fun releaseCaptures() {
        captures.clear()
        frontReports.clear()
        selfie = null
    }

    /**
     * Everything the orchestrator sees is a [DeepIDVException], so a capture
     * surface that somehow reported something else is wrapped rather than passed
     * through and breaking that promise.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException = error as? DeepIDVException
        ?: DeepIDVException.captureFailed(UNEXPECTED_FAILURE, error)

    private companion object {
        /** iOS's message for an error that is not a `DeepIDVException`. */
        const val UNEXPECTED_FAILURE = "Identity verification failed unexpectedly."
    }
}

/** What back does in a phase of the ID step. */
internal enum class StepBack {
    /** Back cancels the step. */
    CANCEL,

    /** Back is consumed and does nothing (an upload is in flight). */
    SWALLOW,

    /** A capture surface owns back, or the step has already reported. */
    NOT_OURS,
}

/**
 * What back does in this phase. While submitting it is swallowed: iOS offers no
 * cancel mid-upload, and the host's back handler must not be reached either.
 */
internal fun IdVerificationStepModel.Phase.back(): StepBack = when (this) {
    IdVerificationStepModel.Phase.Preparing,
    is IdVerificationStepModel.Phase.SelectingType,
    is IdVerificationStepModel.Phase.Retry,
    -> StepBack.CANCEL

    IdVerificationStepModel.Phase.Submitting -> StepBack.SWALLOW

    is IdVerificationStepModel.Phase.CapturingDocument,
    IdVerificationStepModel.Phase.CapturingSelfie,
    IdVerificationStepModel.Phase.Finished,
    -> StepBack.NOT_OURS
}
