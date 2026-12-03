package com.deepidv.ui.reverify

import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.LivenessUploadUrls
import com.deepidv.ReVerificationServicing
import com.deepidv.ReVerifyDecision
import com.deepidv.ReVerifyResult
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.liveness.CaptureResult
import com.deepidv.ui.liveness.encodeTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the re-verify screen renders. */
internal sealed interface ReVerifyPhase {

    /** `create`, and every `startLiveness` (the first attempt and each new one). */
    data object Checking : ReVerifyPhase

    /**
     * Capturing. The screen keys the capture surface on the session's
     * `livenessSessionId`, so every attempt gets a fresh capture controller.
     * [attemptsRemaining] is `null` on the first attempt.
     */
    data class Liveness(
        val session: CustomLivenessSession,
        val attemptsRemaining: Int?,
        val guidance: ReVerifyGuidance,
    ) : ReVerifyPhase

    /** `upload-url` and the PUTs. */
    data object Uploading : ReVerifyPhase

    /** `complete`: synchronous, up to ~25 s server-side. */
    data object Deciding : ReVerifyPhase

    /** Terminal. `onResult` has already fired; the screen renders nothing. */
    data class Outcome(val result: Result<ReVerifyResult>) : ReVerifyPhase

    /** On-screen error: "Try again" when `canRetry`, "Close" always. */
    data class Failed(val error: DeepIDVException) : ReVerifyPhase
}

/** The banner the capture screen shows for an attempt. */
internal enum class ReVerifyGuidance {
    INITIAL,

    /** The last capture wasn't matched to anyone. */
    RETRY_MISMATCH,

    /** The last capture didn't pass the liveness check. */
    RETRY_LIVENESS,
}

/**
 * Drives one re-verification: `create → startLiveness → (the screen captures) →
 * upload-url + PUTs → complete`, then repeats the liveness leg on a `retry` /
 * `retry_liveness` decision. Fires [onResult] exactly once. Ported from iOS
 * `ReVerifyFlowModel`.
 *
 * Every entry point is called on one thread (the screen's, Main) and all work
 * runs in [scope]. One job runs at a time; a job cancelled by [cancel], or still
 * running when the flow finished, never touches the phase again.
 *
 * Branches only on [DeepIDVException.code] / [DeepIDVException.kind], never on
 * the message. No capture is kept once the run has finished.
 */
internal class ReVerifyFlowModel(
    private val workflowId: String,
    email: String,
    private val service: ReVerificationServicing,
    private val scope: CoroutineScope,
    private val cameraAuthorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
    private val onResult: (Result<ReVerifyResult>) -> Unit,
) {

    /** Where a failure resumes from: the call that was running when it happened. */
    private sealed interface ResumePoint {
        /** `create` failed. */
        data object Create : ResumePoint

        /** The camera pre-check or `startLiveness` failed, or the capture failed. */
        data object StartLiveness : ResumePoint

        /** `upload-url` or a PUT failed; [urls] is `null` until they are minted. */
        class Upload(val capture: CaptureResult, val urls: LivenessUploadUrls?) : ResumePoint

        /** `complete` failed. */
        class Complete(val capture: CaptureResult, val urls: LivenessUploadUrls) : ResumePoint
    }

    private val _phase = MutableStateFlow<ReVerifyPhase>(ReVerifyPhase.Checking)
    val phase: StateFlow<ReVerifyPhase> = _phase.asStateFlow()

    /** Trimmed once here; `create` sends it as is. */
    private val email = email.trim()

    private var job: Job? = null
    private var hasStarted = false
    private var hasFinished = false
    private var reVerificationId: String? = null

    /** Set next to every [ReVerifyPhase.Failed]; `null` there means not retryable. */
    private var resumePoint: ResumePoint? = null

    /** The call running now: where a failure resumes from. */
    private var inFlight: ResumePoint = ResumePoint.Create

    // The attempt state Liveness is built from. Kept here, not only in the phase,
    // so it survives a failed `startLiveness`. Only a `complete` decision changes it.
    private var attemptsRemaining: Int? = null
    private var guidance = ReVerifyGuidance.INITIAL

    // MARK: - Intent (driven by the screen)

    /**
     * Creates the re-verification and starts the first attempt, once. A blank
     * email is a host programming error: it ends the run with `VALIDATION` and
     * no screen, before any request.
     */
    fun start() {
        if (hasStarted || hasFinished) return
        hasStarted = true
        if (email.isEmpty()) {
            finish(Result.failure(DeepIDVException.validation("Re-verification needs the applicant's email.")))
            return
        }
        launch { runFromCreate() }
    }

    /**
     * The capture for [livenessSessionId] finished: upload it and decide.
     * Ignored unless that attempt is the one on screen.
     */
    fun captured(result: CaptureResult, livenessSessionId: String) {
        if (!isCapturing(livenessSessionId)) return
        _phase.value = ReVerifyPhase.Uploading
        launch { runUpload(result, minted = null) }
    }

    /**
     * The capture for [livenessSessionId] failed. A new attempt needs a new
     * script, so this resumes at `startLiveness`. Ignored unless that attempt is
     * the one on screen.
     */
    fun captureFailed(error: DeepIDVException, livenessSessionId: String) {
        if (!isCapturing(livenessSessionId)) return
        handle(error, ResumePoint.StartLiveness)
    }

    /** Whether the failure screen offers "Try again". */
    val canRetry: Boolean
        get() = !hasFinished && _phase.value is ReVerifyPhase.Failed && resumePoint != null

    /** "Try again": re-runs only the call that failed. A no-op unless [canRetry]. */
    fun retry() {
        if (!canRetry) return
    }

    /** "Close" on the failure screen: delivers the original error. */
    fun dismissFailure() {
        val failed = _phase.value as? ReVerifyPhase.Failed ?: return
        finish(Result.failure(failed.error))
    }

    /**
     * The host removed the screen before an outcome. No request is sent; the
     * server row expires on its own.
     */
    fun cancel() {
        if (hasFinished) return
        job?.cancel()
        finish(Result.failure(DeepIDVException.cancelled("Re-verification was cancelled.")))
    }

    // MARK: - Steps

    private suspend fun runFromCreate() {
        _phase.value = ReVerifyPhase.Checking
        inFlight = ResumePoint.Create
        val session = service.create(workflowId, email)
        checkActive()
        reVerificationId = session.reVerificationId
        runStartLiveness()
    }

    private suspend fun runStartLiveness() {
        _phase.value = ReVerifyPhase.Checking
        inFlight = ResumePoint.StartLiveness
        val id = requireReVerificationId()
        if (!cameraAuthorized()) {
            throw DeepIDVException.cameraPermissionDenied("Camera access is required for re-verification.")
        }
        checkActive()
        val session = service.startLiveness(id)
        checkActive()
        _phase.value = ReVerifyPhase.Liveness(session, attemptsRemaining, guidance)
    }

    private suspend fun runUpload(capture: CaptureResult, minted: LivenessUploadUrls?) {
        _phase.value = ReVerifyPhase.Uploading
        inFlight = ResumePoint.Upload(capture, minted)
        val id = requireReVerificationId()
        val urls = minted ?: service.requestUploadUrls(
            id,
            capture.frames.size,
            if (capture.clip != null) "video/mp4" else null,
        ).also {
            checkActive()
            inFlight = ResumePoint.Upload(capture, it)
        }
        service.uploadFrames(capture.frames, encodeTimeline(capture.timeline), capture.clip, urls)
        checkActive()
        runComplete(capture, urls)
    }

    private suspend fun runComplete(capture: CaptureResult, urls: LivenessUploadUrls) {
        _phase.value = ReVerifyPhase.Deciding
        inFlight = ResumePoint.Complete(capture, urls)
        val id = requireReVerificationId()
        val outcome = service.completeLiveness(id)
        checkActive()

        when (outcome.decision) {
            ReVerifyDecision.VERIFIED -> {
                val userId = outcome.userId
                val originalSessionId = outcome.originalSessionId
                if (userId == null || originalSessionId == null) {
                    // Not retryable: a repeat `complete` replays this same decision.
                    throw DeepIDVException.validation(
                        "Re-verification returned a verified decision without its user or original session.",
                    )
                }
                finish(Result.success(ReVerifyResult.Verified(id, originalSessionId, userId)))
            }
            ReVerifyDecision.RETRY -> {
                attemptsRemaining = outcome.attemptsRemaining
                guidance = ReVerifyGuidance.RETRY_MISMATCH
                runStartLiveness()
            }
            ReVerifyDecision.RETRY_LIVENESS -> {
                // Liveness-only attempts don't consume budget, so the count is
                // unchanged, but a first-attempt `retry_liveness` still fills it in.
                attemptsRemaining = outcome.attemptsRemaining
                guidance = ReVerifyGuidance.RETRY_LIVENESS
                runStartLiveness()
            }
            ReVerifyDecision.FAILED -> {
                // The wire carries no reason, so the counters are the only signal.
                // A recognised-but-ineligible face on the last attempt therefore
                // reads as AttemptsExhausted (accepted, as iOS).
                val exhausted = outcome.attempts.failed >= outcome.attempts.max
                val reason = if (exhausted) {
                    ReVerifyResult.FailureReason.AttemptsExhausted
                } else {
                    ReVerifyResult.FailureReason.NotReVerified
                }
                finish(Result.success(ReVerifyResult.Failed(reason)))
            }
        }
    }

    // MARK: - Error routing

    /**
     * Runs [work] as the one in-flight job and routes whatever it throws:
     * [DeepIDVException] to [handle], cancellation silently, anything else to
     * [handle] as a `NETWORK` error. A job that was cancelled, or whose flow
     * finished, routes nothing.
     */
    private fun launch(work: suspend () -> Unit) {
        job = scope.launch {
            try {
                // A job cancelled before it first ran must not set a phase over Outcome.
                checkActive()
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeepIDVException) {
                if (!isActive || hasFinished) return@launch
                handle(e, inFlight)
            } catch (e: Exception) {
                // e.g. a raw IOException from a PUT transport failure.
                if (!isActive || hasFinished) return@launch
                handle(unexpected(e), inFlight)
            }
        }
    }

    /**
     * Where every failure lands, with the point it would resume from. The iOS
     * error rule (not-eligible and expired outcomes, Close-only kinds, the
     * server recovery codes) is not ported yet: every failure stops on the
     * failure screen with Close only.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun handle(error: DeepIDVException, resume: ResumePoint) {
        fail(error, resume = null)
    }

    private fun fail(error: DeepIDVException, resume: ResumePoint?) {
        resumePoint = resume
        _phase.value = ReVerifyPhase.Failed(error)
    }

    /** Once: latches, drops every capture reference, publishes Outcome and reports. */
    private fun finish(result: Result<ReVerifyResult>) {
        if (hasFinished) return
        hasFinished = true
        resumePoint = null
        inFlight = ResumePoint.Create
        _phase.value = ReVerifyPhase.Outcome(result)
        onResult(result)
    }

    // MARK: - Helpers

    private fun isCapturing(livenessSessionId: String): Boolean {
        if (hasFinished) return false
        val liveness = _phase.value as? ReVerifyPhase.Liveness ?: return false
        return liveness.session.livenessSessionId == livenessSessionId
    }

    /** A prompt that throws counts as a refusal, as in the custom liveness model. */
    private suspend fun cameraAuthorized(): Boolean = when (cameraAuthorizer.status()) {
        CameraAuthorizationStatus.AUTHORIZED -> true
        CameraAuthorizationStatus.DENIED -> false
        CameraAuthorizationStatus.NOT_DETERMINED -> try {
            cameraAuthorizer.request()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Stops a chain whose job was cancelled, or whose flow finished, while a call
     * was in flight; [launch] treats the [CancellationException] as a silent return.
     */
    private suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
        if (hasFinished) throw CancellationException(null)
    }

    private fun requireReVerificationId(): String =
        reVerificationId ?: throw DeepIDVException.validation("Re-verification has no id yet.")

    private fun unexpected(error: Exception): DeepIDVException =
        DeepIDVException.network("Re-verification failed unexpectedly.", error)
}
