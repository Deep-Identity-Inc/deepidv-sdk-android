@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness

import com.deepidv.CustomFaceLivenessServicing
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Drives one custom liveness attempt at a time: `create → (the screen captures)
 * → upload → fetch`, reporting through [onResult] **once per attempt**. Ported
 * from iOS `CustomFaceLivenessModel`, plus the camera pre-check iOS keeps in its
 * view ([begin]).
 *
 * Knows nothing about the camera or the choreography — [CaptureRun] does that
 * and hands the capture to [submit] — so it runs headless in tests.
 *
 * Every entry point is called on one thread (the screen's, Main). Work runs in
 * [scope]; a job cancelled by [retry], [cancel] or [abandon] never reports, even
 * if the service call it was waiting on returns anyway.
 */
internal class CustomFaceLivenessModel(
    private val service: CustomFaceLivenessServicing,
    private val sessionId: String,
    private val scope: CoroutineScope,
    private val authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
    private val onResult: (Result<FaceLivenessResult>) -> Unit,
) {

    /** Where the attempt is. */
    sealed interface State {
        /** Not started, or about to start again. */
        data object Idle : State

        /** Asking the server for a session and its script. */
        data object Creating : State

        /** Camera access was refused. Terminal: nothing reports after it. */
        data object PermissionDenied : State

        /** The screen is running [session]'s script on the camera. */
        data class Capturing(val session: CustomLivenessSession) : State

        /** Sending the frames, timeline and clip. */
        data object Uploading : State

        /** Asking the server for the verdict. */
        data object Fetching : State

        /** The attempt produced a verdict, pass or not. */
        data class Finished(val result: FaceLivenessResult) : State

        /** The attempt ended in [error]. */
        data class Failed(val error: DeepIDVException) : State

        /**
         * The person backed out ([cancel]) and `CANCELLED` was reported.
         * Terminal: no Try again, nothing reports after it, and back belongs to
         * the host, which is expected to remove the screen.
         */
        data object Cancelled : State

        /** Whether back belongs to the check (an attempt is in progress) rather than to the host. */
        val ownsBack: Boolean
            get() = when (this) {
                Idle, Creating, is Capturing, Uploading, Fetching -> true
                PermissionDenied, Cancelled, is Finished, is Failed -> false
            }
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null
    private var began = false
    private var inert = false

    /**
     * Checks camera access, then starts. Runs once per model. A refusal — a
     * denied status, a declined prompt or a prompt that throws — reports
     * `CAMERA_PERMISSION_DENIED` and leaves the model in [State.PermissionDenied].
     */
    fun begin() {
        if (began || inert || isReported()) return
        began = true
        when (authorizer.status()) {
            CameraAuthorizationStatus.AUTHORIZED -> start()
            CameraAuthorizationStatus.DENIED -> refuse()
            CameraAuthorizationStatus.NOT_DETERMINED -> job = scope.launch {
                val granted = try {
                    authorizer.request()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                ensureActive()
                if (granted) start() else refuse()
            }
        }
    }

    /** Creates a session and publishes it for the screen to capture. Only from [State.Idle]. */
    fun start() {
        if (inert || _state.value != State.Idle) return
        _state.value = State.Creating
        launchAttempt {
            val session = service.createSession(sessionId)
            ensureActive()
            _state.value = State.Capturing(session)
        }
    }

    /**
     * The screen finished capturing: upload, then fetch the verdict. Only from
     * [State.Capturing]. No frames is a retryable capture failure, never an
     * empty upload the server would reject for good (Android Decision 6b; the
     * capture controller already refuses this, so it is defence in depth).
     */
    fun submit(frames: List<ByteArray>, timeline: ByteArray, clip: ByteArray?) {
        if (inert || _state.value !is State.Capturing) return
        if (frames.isEmpty()) {
            captureFailed(DeepIDVException.captureFailed(CustomLivenessCaptureController.NO_FRAMES))
            return
        }
        _state.value = State.Uploading
        launchAttempt {
            // The clip goes up as video/mp4, and is asked for only when there is one.
            val urls = service.requestUploadUrls(sessionId, frames.size, if (clip != null) "video/mp4" else null)
            ensureActive()
            service.uploadFrames(frames, timeline, clip, urls)
            ensureActive()
            _state.value = State.Fetching
            val result = service.fetchResult(sessionId)
            ensureActive()
            emit(Result.success(result))
        }
    }

    /** Try again: drops the current attempt and starts a fresh session. Not after a refusal or a cancel. */
    fun retry() {
        if (inert || _state.value == State.PermissionDenied || _state.value == State.Cancelled) return
        job?.cancel()
        job = null
        _state.value = State.Idle
        start()
    }

    /**
     * The person backed out: stops the attempt and reports `CANCELLED`,
     * synchronously, unless the attempt already reported, and leaves the model
     * in the terminal [State.Cancelled]. Idempotent.
     */
    fun cancel() {
        if (inert || isReported()) return
        job?.cancel()
        job = null
        _state.value = State.Cancelled
        onResult(Result.failure(DeepIDVException.cancelled("Face liveness was cancelled.")))
    }

    /** Stops the attempt and goes inert without reporting: the caller has already ended the step. */
    fun abandon() {
        inert = true
        job?.cancel()
        job = null
    }

    /** The capture failed (camera, timeout, no frames). Only from [State.Capturing]. */
    fun captureFailed(error: DeepIDVException) {
        if (inert || _state.value !is State.Capturing) return
        emit(Result.failure(error))
    }

    private fun launchAttempt(block: suspend CoroutineScope.() -> Unit) {
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ensureActive()
                emit(Result.failure(e as? DeepIDVException ?: DeepIDVException.network("Custom liveness failed.", e)))
            }
        }
    }

    private fun refuse() {
        if (inert || isReported()) return
        _state.value = State.PermissionDenied
        onResult(
            Result.failure(
                DeepIDVException.cameraPermissionDenied("Camera access is required for the liveness check."),
            ),
        )
    }

    /** At most once per attempt. */
    private fun emit(result: Result<FaceLivenessResult>) {
        if (inert || isReported()) return
        _state.value = result.fold(
            onSuccess = { State.Finished(it) },
            onFailure = { State.Failed(it as DeepIDVException) },
        )
        onResult(result)
    }

    private fun isReported(): Boolean = when (_state.value) {
        is State.Finished, is State.Failed, State.PermissionDenied, State.Cancelled -> true
        else -> false
    }
}
