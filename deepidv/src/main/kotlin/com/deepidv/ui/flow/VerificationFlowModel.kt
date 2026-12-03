package com.deepidv.ui.flow

import androidx.annotation.StringRes
import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.IdentityVerifyResult
import com.deepidv.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sequences the guided verification: type → document → selfie → anti-cheat →
 * verify.
 *
 * Compose-free like the capture models, and for the same reason — the ordering
 * rules are the part worth testing, and they run on a JVM with a lambda standing
 * in for the endpoint.
 *
 * Every transition is guarded on the step it is coming from as well as on
 * whether the flow has already ended. Capture screens report asynchronously, and
 * a result arriving after a cancellation must not restart a flow that is over.
 *
 * The anti-cheat step is optional: with no [antiCheat] seam (no iGaming session
 * given) the flow goes straight from the selfie to verification and the step
 * never appears. When present it is handed the selfie already captured — no
 * second capture — and one job covers it and the verify call, so a
 * cancellation during either abandons both.
 */
internal class VerificationFlowModel(
    private val scope: CoroutineScope,
    private val antiCheat: (suspend (image: FileInput) -> AntiCheatResult)? = null,
    private val verify: suspend (
        documentFront: FileInput,
        documentBack: FileInput?,
        selfie: FileInput,
        type: DocumentType,
    ) -> IdentityVerifyResult,
    private val onResult: (Result<DeepIDVVerificationResult>) -> Unit,
) {

    /** Where the flow currently is. */
    enum class Step {
        /** Choosing which document to scan. */
        SELECT_TYPE,

        /** Capturing the document's side(s). */
        CAPTURE_DOCUMENT,

        /** Capturing the selfie. */
        CAPTURE_SELFIE,

        /** The selfie is being checked for duplicates and self-exclusion. */
        ANTI_CHEAT,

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
    private var runJob: Job? = null
    private var documentFront: FileInput? = null
    private var documentBack: FileInput? = null

    /** Whether any captured image is still held — never once the flow has finished. */
    internal val holdsCaptures: Boolean
        get() = documentFront != null || documentBack != null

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

    /** Runs the anti-cheat check on [selfie] (when configured), then verifies. */
    fun selfieCaptured(selfie: FileInput) {
        if (hasFinished || _step.value != Step.CAPTURE_SELFIE) return
        val front = documentFront ?: return
        val back = documentBack
        val check = antiCheat
        _step.value = if (check == null) Step.VERIFYING else Step.ANTI_CHEAT
        runJob = scope.launch {
            val antiCheatResult = if (check == null) {
                null
            } else {
                runAntiCheat(check, selfie) ?: return@launch
            }
            _step.value = Step.VERIFYING
            runVerify(front, back, selfie, antiCheatResult)
        }
    }

    /** Ends the flow with whatever went wrong during selfie capture. */
    fun selfieFailed(error: Throwable) {
        if (hasFinished || _step.value != Step.CAPTURE_SELFIE) return
        finish(Result.failure(asDeepIDVException(error)))
    }

    /** Ends the flow as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        // Read before finishing, which lets go of it.
        val job = runJob
        finish(Result.failure(DeepIDVException.cancelled("Identity verification was cancelled.")))
        // A verdict nobody is waiting for is not worth finishing the request for.
        job?.cancel()
    }

    /**
     * Runs [check] on the captured [selfie]. Returns the result when the flow
     * goes on to verify, or `null` when it has ended: a `block` action (the
     * server has already failed the session) or an error. Every other verdict,
     * a flagged duplicate included, rides the result for the host to act on.
     */
    private suspend fun runAntiCheat(
        check: suspend (FileInput) -> AntiCheatResult,
        selfie: FileInput,
    ): AntiCheatResult? {
        val result = try {
            check(selfie)
        } catch (e: DeepIDVException) {
            finish(Result.failure(e))
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(Result.failure(DeepIDVException.network("Anti-cheat check failed.", e)))
            return null
        }
        if (result.isBlocked) {
            finish(
                Result.failure(
                    DeepIDVException.antiCheatBlocked(
                        "The anti-cheat check blocked this session (verdict: ${result.verdict.debugName()}).",
                    ),
                ),
            )
            return null
        }
        return result
    }

    private suspend fun runVerify(
        front: FileInput,
        back: FileInput?,
        selfie: FileInput,
        antiCheatResult: AntiCheatResult?,
    ) {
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
        finish(Result.success(DeepIDVVerificationResult(identity = identity, antiCheat = antiCheatResult)))
    }

    /**
     * Everything a host catches from this flow is a [DeepIDVException], so a
     * capture screen that somehow reported something else is wrapped rather than
     * passed through and breaking that promise.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException = error as? DeepIDVException
        ?: DeepIDVException.captureFailed("Identity verification failed.", error)

    /**
     * Reports the outcome, at most once for the life of the model, and lets go of
     * the applicant's images: a host can keep this model alive after the screen
     * has gone, and the photos must not outlive the run they were taken for.
     */
    private fun finish(result: Result<DeepIDVVerificationResult>) {
        if (hasFinished) return
        hasFinished = true
        documentFront = null
        documentBack = null
        runJob = null
        _finished.value = true
        onResult(result)
    }
}

/**
 * The verdict as the iOS SDK prints it (Swift's description of its enum case),
 * so the blocked message reads the same on both platforms.
 */
internal fun AntiCheatResult.Verdict.debugName(): String = when (this) {
    AntiCheatResult.Verdict.Duplicate -> "duplicate"
    AntiCheatResult.Verdict.Unique -> "unique"
    AntiCheatResult.Verdict.Unavailable -> "unavailable"
    AntiCheatResult.Verdict.SelfExclusion -> "selfExclusion"
    is AntiCheatResult.Verdict.Unknown -> "unknown(\"$raw\")"
}

/** The wait screen's title for [step], or `null` when [step] is not a wait. */
@StringRes
internal fun guidedProgressTitle(step: VerificationFlowModel.Step): Int? = when (step) {
    VerificationFlowModel.Step.ANTI_CHEAT -> R.string.deepidv_checking_your_photo
    VerificationFlowModel.Step.VERIFYING -> R.string.deepidv_verifying_your_identity
    else -> null
}
