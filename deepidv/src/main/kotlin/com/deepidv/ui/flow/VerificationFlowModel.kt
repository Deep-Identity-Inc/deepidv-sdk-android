package com.deepidv.ui.flow

import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentType
import com.deepidv.FaceLivenessResult
import com.deepidv.FileInput
import com.deepidv.IdentityVerifyResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sequences the guided verification: pick a document, capture it, take a selfie,
 * prove the face is live, verify.
 *
 * Compose-free like the capture models, and for the same reason — the ordering
 * rules are the part worth testing, and they run on a JVM with a lambda standing
 * in for the endpoint.
 *
 * Every transition is guarded on the step it is coming from as well as on
 * whether the flow has already ended. Capture screens report asynchronously, and
 * a result arriving after a cancellation must not restart a flow that is over.
 */
internal class VerificationFlowModel(
    private val scope: CoroutineScope,
    private val verify: suspend (
        documentFront: FileInput,
        documentBack: FileInput?,
        selfie: FileInput,
        type: DocumentType,
    ) -> IdentityVerifyResult,
    private val onResult: (Result<DeepIDVVerificationResult>) -> Unit,
    private val includeLiveness: Boolean = true,
) {

    /** Where the flow currently is. */
    enum class Step {
        /** Choosing which document to scan. */
        SELECT_TYPE,

        /** Capturing the document's side(s). */
        CAPTURE_DOCUMENT,

        /** Capturing the selfie. */
        CAPTURE_SELFIE,

        /** Running the liveness challenge. Skipped when it was not asked for. */
        LIVENESS,

        /** Images are away and the verdict is being fetched. */
        VERIFYING,
    }

    private val _step = MutableStateFlow(Step.SELECT_TYPE)
    val step: StateFlow<Step> = _step.asStateFlow()

    private val _finished = MutableStateFlow(false)

    /** Whether the result has been reported; nothing further can happen after it has. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    /**
     * The chosen document.
     *
     * Starts as [DocumentType.AUTO], which is never what the flow ends up
     * sending: the picker is the first step and always sets a concrete type
     * before anything is captured.
     */
    var documentType: DocumentType = DocumentType.AUTO
        private set

    private var hasFinished = false
    private var verifyJob: Job? = null
    private var documentFront: FileInput? = null
    private var documentBack: FileInput? = null
    private var selfie: FileInput? = null
    private var livenessResult: FaceLivenessResult? = null

    /** Records the choice and opens the camera. */
    fun selectType(type: DocumentType) {
        if (hasFinished || _step.value != Step.SELECT_TYPE) return
        documentType = type
        _step.value = Step.CAPTURE_DOCUMENT
    }

    /** Stores the document images and moves on to the selfie. */
    fun documentCaptured(front: FileInput, back: FileInput?) {
        if (hasFinished || _step.value != Step.CAPTURE_DOCUMENT) return
        documentFront = front
        documentBack = back
        _step.value = Step.CAPTURE_SELFIE
    }

    /** Ends the flow with whatever went wrong during document capture. */
    fun documentFailed(error: Throwable) {
        if (hasFinished || _step.value != Step.CAPTURE_DOCUMENT) return
        finish(Result.failure(asDeepIDVException(error)))
    }

    /** Stores the selfie, then either runs the liveness check or verifies. */
    fun selfieCaptured(selfie: FileInput) {
        if (hasFinished || _step.value != Step.CAPTURE_SELFIE) return
        if (documentFront == null) return
        this.selfie = selfie
        if (includeLiveness) _step.value = Step.LIVENESS else startVerify()
    }

    /** Ends the flow with whatever went wrong during selfie capture. */
    fun selfieFailed(error: Throwable) {
        if (hasFinished || _step.value != Step.CAPTURE_SELFIE) return
        finish(Result.failure(asDeepIDVException(error)))
    }

    /**
     * Records the liveness verdict and verifies.
     *
     * A verdict that says the face was not live rides along rather than ending
     * the flow. The screen only reports one here on a pass, or when the person
     * chose to carry on regardless — and in the second case the aggregate says
     * so, which is exactly what a caller needs in order to decide differently.
     */
    fun livenessCompleted(result: FaceLivenessResult) {
        if (hasFinished || _step.value != Step.LIVENESS) return
        livenessResult = result
        startVerify()
    }

    /** Ends the flow with whatever went wrong during the liveness check. */
    fun livenessFailed(error: Throwable) {
        if (hasFinished || _step.value != Step.LIVENESS) return
        finish(Result.failure(asDeepIDVException(error)))
    }

    /** Ends the flow as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        finish(Result.failure(DeepIDVException.cancelled("Identity verification was cancelled.")))
        // A verdict nobody is waiting for is not worth finishing the request for.
        verifyJob?.cancel()
        verifyJob = null
    }

    private fun startVerify() {
        val front = documentFront ?: return
        val selfie = selfie ?: return
        _step.value = Step.VERIFYING
        verifyJob = scope.launch { runVerify(front, documentBack, selfie) }
    }

    private suspend fun runVerify(front: FileInput, back: FileInput?, selfie: FileInput) {
        val identity = try {
            verify(front, back, selfie, documentType)
        } catch (e: DeepIDVException) {
            finish(Result.failure(e))
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(Result.failure(DeepIDVException.captureFailed("Identity verification failed.", e)))
            return
        }
        finish(
            Result.success(
                DeepIDVVerificationResult(identity = identity, liveness = livenessResult),
            ),
        )
    }

    /**
     * Everything a host catches from this flow is a [DeepIDVException], so a
     * capture screen that somehow reported something else is wrapped rather than
     * passed through and breaking that promise.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException = error as? DeepIDVException
        ?: DeepIDVException.captureFailed("Identity verification failed.", error)

    /** Reports the outcome, at most once for the life of the model. */
    private fun finish(result: Result<DeepIDVVerificationResult>) {
        if (hasFinished) return
        hasFinished = true
        _finished.value = true
        onResult(result)
    }
}
