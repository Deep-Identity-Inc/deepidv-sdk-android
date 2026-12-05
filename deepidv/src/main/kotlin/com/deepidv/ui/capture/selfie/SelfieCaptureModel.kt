package com.deepidv.ui.capture.selfie

import androidx.compose.ui.graphics.ImageBitmap
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The selfie capture state machine.
 *
 * The document model's single-shot sibling, and simpler for it: one image, no
 * phases, no flip. It hands back a [FileInput] rather than calling an endpoint,
 * because a selfie on its own is not something the API has an opinion about — it
 * is one half of an identity check the caller assembles.
 */
internal class SelfieCaptureModel(
    private val controller: CameraController,
    private val evaluator: FaceFrameEvaluator,
    private val encoder: StillEncoder,
    private val authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
    private val tunables: SelfieCaptureTunables = SelfieCaptureTunables(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val scope: CoroutineScope,
    /**
     * Where face detection and the image encoding run. The screen passes a
     * background dispatcher so the detector never blocks the UI thread; tests
     * leave it empty so everything stays on the test scheduler.
     */
    private val analysisContext: CoroutineContext = EmptyCoroutineContext,
    /**
     * Turns the encoded selfie into the picture frozen in the oval. Runs on
     * [analysisContext]; `null`, or a decoder that throws, freezes the oval
     * without a picture.
     */
    private val previewDecoder: (FileInput) -> ImageBitmap? = { null },
    private val onResult: (Result<FileInput>) -> Unit,
) {

    /** Everything the overlay draws from. */
    data class State(
        /** The current hint, or `null` when the frame is good. */
        val guidance: SelfieGuidance? = null,
        /** Whether the manual shutter has been offered. */
        val manualShutterVisible: Boolean = false,
        /** Whether camera access was refused. */
        val permissionDenied: Boolean = false,
        /**
         * Whether the result has been reported. Nothing further can happen: the
         * screen should stop intercepting back and let the host move on.
         */
        val finished: Boolean = false,
        /** Whether the photo has been taken and is frozen in the oval, not yet reported. */
        val captured: Boolean = false,
        /** The photo frozen in the oval, when it could be decoded. */
        val capturedImage: ImageBitmap? = null,
    )

    private val analyzer = SelfieCaptureAnalyzer(tunables)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var captureJob: Job? = null
    private var shutterTimer: Job? = null
    private var finished = false
    private var cancelled = false
    private var manualRequested = false
    private var autoCaptureAllowedAt: TimeMark? = null

    /** Starts the camera and the capture loop. Does nothing if already running or done. */
    fun run() {
        if (finished || cancelled || captureJob != null) return
        captureJob = scope.launch { captureLoop() }
    }

    /**
     * Fires the shutter on the next frame regardless of what the gates say.
     *
     * Not held back by the warm-up either: an explicit press is a decision, and
     * making it wait would read as a broken button.
     */
    fun triggerManualCapture() {
        if (finished || cancelled) return
        manualRequested = true
    }

    /** Ends the capture as a cancellation, which is not a failure. */
    fun cancel() {
        if (finished) return
        cancelled = true
        shutterTimer?.cancel()
        controller.stop()
        finish(Result.failure(DeepIDVException.cancelled("Selfie capture was cancelled.")))
        // Stop collecting too: the loop may be parked inside a shutter call that
        // will never come back now that the camera is closing.
        captureJob?.cancel()
        captureJob = null
    }

    /** Tears everything down without reporting anything. */
    fun dispose() {
        finished = true
        shutterTimer?.cancel()
        shutterTimer = null
        captureJob?.cancel()
        captureJob = null
        controller.stop()
    }

    private suspend fun captureLoop() {
        if (!ensureAuthorized()) return

        try {
            controller.start()
        } catch (e: DeepIDVException) {
            finish(Result.failure(e))
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(Result.failure(DeepIDVException.captureFailed("Unable to start the camera.", e)))
            return
        }

        autoCaptureAllowedAt = timeSource.markNow() + tunables.autoCaptureWarmup
        shutterTimer = scope.launch {
            delay(tunables.autoCaptureTimeout)
            if (!finished) _state.update { it.copy(manualShutterVisible = true) }
        }

        controller.frames
            .takeWhile { !finished }
            .collect { frame -> onFrame(frame) }

        if (!finished) {
            finish(
                Result.failure(
                    DeepIDVException.captureFailed(
                        "The camera stopped before a selfie could be captured.",
                    ),
                ),
            )
        }
    }

    private suspend fun onFrame(frame: CameraFrame) {
        if (finished || cancelled) return
        if (manualRequested) {
            manualRequested = false
            capture(frame)
            return
        }
        val quality = withContext(analysisContext) { evaluator.quality(frame) }
        if (finished || cancelled) return
        if (!shouldCapture(quality)) return
        capture(frame)
    }

    private fun shouldCapture(quality: FaceQuality): Boolean {
        return when (val decision = analyzer.evaluate(quality)) {
            is SelfieCaptureDecision.Capture -> {
                // Framed correctly, but still inside the warm-up. Keep showing the
                // hold-steady hint rather than a new one: nothing is wrong, and
                // telling someone to adjust a good frame would make it worse.
                val ready = autoCaptureAllowedAt?.hasPassedNow() != false
                _state.update { it.copy(guidance = SelfieGuidance.HOLD_STEADY) }
                ready
            }

            is SelfieCaptureDecision.Guide -> {
                _state.update { it.copy(guidance = decision.hint) }
                false
            }
        }
    }

    private suspend fun capture(streamed: CameraFrame) {
        shutterTimer?.cancel()
        shutterTimer = null

        val still = try {
            controller.captureStill()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            streamed
        }
        controller.stop()

        val image = try {
            withContext(analysisContext) { encoder.encode(still) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(Result.failure(DeepIDVException.captureFailed("Unable to process the selfie.", e)))
            return
        }
        showCaptured(image)
        // cancel() reported while the photo was frozen; the photo is not reported over it.
        if (cancelled) return
        finish(Result.success(image))
    }

    /** Freezes the photo in the oval, with its tick, for [SelfieCaptureTunables.capturedDisplay]. */
    private suspend fun showCaptured(image: FileInput) {
        if (!tunables.capturedDisplay.isPositive()) return
        val preview = try {
            withContext(analysisContext) { previewDecoder(image) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
        _state.update {
            it.copy(captured = true, capturedImage = preview, guidance = null, manualShutterVisible = false)
        }
        delay(tunables.capturedDisplay)
    }

    /** Returns whether the camera may be opened, reporting the refusal if not. */
    private suspend fun ensureAuthorized(): Boolean {
        val granted = when (authorizer.status()) {
            CameraAuthorizationStatus.AUTHORIZED -> true
            CameraAuthorizationStatus.NOT_DETERMINED -> requestOrDeny()
            CameraAuthorizationStatus.DENIED -> false
        }
        if (granted) return true

        _state.update { it.copy(permissionDenied = true) }
        finish(
            Result.failure(
                DeepIDVException.cameraPermissionDenied(
                    "Camera access is required to take a selfie.",
                ),
            ),
        )
        return false
    }

    /**
     * Asks for the permission, treating a prompt that fails as a refusal: the
     * person was not asked, so the camera cannot be opened, and that has to
     * surface as a result rather than escape the capture loop.
     */
    private suspend fun requestOrDeny(): Boolean = try {
        authorizer.request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    /** Reports the outcome, at most once for the life of the model. */
    private fun finish(result: Result<FileInput>) {
        if (finished) return
        finished = true
        shutterTimer?.cancel()
        shutterTimer = null
        _state.update { it.copy(finished = true) }
        onResult(result)
    }
}
