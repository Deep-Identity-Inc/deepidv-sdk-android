package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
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
 * The document capture state machine.
 *
 * Plain Kotlin on purpose — no Android import, no Compose import, no view. The
 * camera, the measuring and the encoding all arrive as interfaces, so the whole
 * of the interesting behaviour (when the shutter fires, what happens at the
 * flip, what a denied permission does) runs on a JVM against a scripted stream
 * and a virtual clock.
 *
 * [Output] is whatever the caller wants the captured images turned into:
 * a scan result for the standalone scanner, the raw pair for the guided flow.
 * The model neither knows nor cares which, it just awaits [complete].
 */
internal class DocumentCaptureModel<Output>(
    private val documentType: DocumentType,
    captureMode: CaptureMode? = null,
    private val controller: CameraController,
    private val evaluator: DocumentFrameEvaluator,
    private val encoder: StillEncoder,
    private val authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
    private val tunables: DocumentCaptureTunables = DocumentCaptureTunables(),
    guide: GuideRect,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val scope: CoroutineScope,
    /**
     * Where the per-frame measuring and the image encoding run. The screen passes
     * a background dispatcher so the edge scan never blocks the UI thread; tests
     * leave it empty so everything stays on the test scheduler.
     */
    private val analysisContext: CoroutineContext = EmptyCoroutineContext,
    private val complete: suspend (front: FileInput, back: FileInput?, type: DocumentType) -> Output,
    private val onResult: (Result<Output>) -> Unit,
) {

    /** Which side is being collected, or whether the images are already away. */
    enum class Phase {
        /** Waiting for the front. */
        CAPTURING_FRONT,

        /** Front is stored; waiting for the reverse. */
        CAPTURING_BACK,

        /** Both sides are in; the result is being fetched. */
        PROCESSING,
    }

    /** Everything the overlay draws from. */
    data class State(
        val phase: Phase = Phase.CAPTURING_FRONT,
        /** The current hint, or `null` when the frame is good. */
        val guidance: CaptureGuidance? = null,
        /** Whether the manual shutter has been offered. */
        val manualShutterVisible: Boolean = false,
        /** Whether camera access was refused. */
        val permissionDenied: Boolean = false,
        /** How far through the hold-still dwell the current frame is, 0–1. */
        val holdProgress: Float = 0f,
        /** Whether the just-captured-a-side confirmation is showing. */
        val showSideCaptured: Boolean = false,
        /**
         * Whether the result has been reported. Nothing further can happen: the
         * screen should stop intercepting back and let the host move on.
         */
        val finished: Boolean = false,
    )

    /** One side or two. Taken from the document type unless the caller overrode it. */
    private val captureMode: CaptureMode = captureMode ?: documentType.captureMode

    /** The cut-out being measured against; replaced by [updateGuide] when the screen resizes. */
    private var guide: GuideRect = guide

    private val analyzer = DocumentCaptureAnalyzer(documentType, tunables)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var captureJob: Job? = null
    private var shutterTimer: Job? = null
    private var finished = false
    private var cancelled = false
    private var manualRequested = false
    private var frontImage: FileInput? = null
    private var dwellStart: TimeMark? = null

    // After the front is taken the camera is still pointed at it, and without a
    // gate the very next frame would be captured as the back. Frames are ignored
    // until the document leaves the guide — or until the grace period runs out,
    // for the person who flips it faster than the stream can notice.
    private var backArmed = true
    private var backArmDeadline: TimeMark? = null

    /** The line shown above the guide, for the side being captured. */
    val instructionText: String
        get() = when {
            _state.value.phase == Phase.PROCESSING -> "Processing…"
            captureMode == CaptureMode.FRONT_ONLY -> "Position your document in the frame"
            _state.value.phase == Phase.CAPTURING_BACK -> "Flip your document and scan the back"
            else -> "Scan the front of your document"
        }

    /** Which side is being collected, or `null` when there is only one to collect. */
    val sideLabel: String?
        get() = when {
            captureMode == CaptureMode.FRONT_ONLY -> null
            _state.value.phase == Phase.CAPTURING_FRONT -> "Front of your ID"
            _state.value.phase == Phase.CAPTURING_BACK -> "Back of your ID"
            else -> null
        }

    /** Starts the camera and the capture loop. Does nothing if already running or done. */
    fun run() {
        if (finished || cancelled || captureJob != null) return
        captureJob = scope.launch { captureLoop() }
    }

    /**
     * Fires the shutter on the next frame regardless of what the gates say.
     *
     * The escape hatch for a document auto-capture cannot lock onto — a laminate
     * that glares under every angle, a dim room, a hand that will not hold still.
     */
    fun triggerManualCapture() {
        if (finished || cancelled) return
        manualRequested = true
    }

    /**
     * Replaces the guide rectangle, for when the surface it was measured on
     * changes shape under a running capture. Takes effect from the next frame.
     */
    fun updateGuide(guide: GuideRect) {
        this.guide = guide
    }

    /** Ends the capture as a cancellation, which is not a failure. */
    fun cancel() {
        if (finished) return
        cancelled = true
        shutterTimer?.cancel()
        controller.stop()
        finish(Result.failure(DeepIDVException.cancelled("Document scanning was cancelled.")))
        // Stop collecting too: the loop may be parked inside a shutter call that
        // will never come back now that the camera is closing.
        captureJob?.cancel()
        captureJob = null
    }

    /**
     * Tears everything down without reporting anything.
     *
     * What a screen leaving composition does. The host navigated away; it did not
     * cancel a scan, and it is not waiting on a result to arrive.
     */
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

        restartShutterTimer()

        // One pass over the stream covers both sides: the flip is a phase change,
        // not a second collection, so nothing has to stop and restart the camera
        // between the front and the back.
        controller.frames
            .takeWhile { !finished }
            .collect { frame -> onFrame(frame) }

        if (!finished) {
            finish(
                Result.failure(
                    DeepIDVException.captureFailed(
                        "The camera stopped before a document could be captured.",
                    ),
                ),
            )
        }
    }

    private suspend fun onFrame(frame: CameraFrame) {
        if (finished || cancelled) return

        // A manual press is a decision, and it does not wait on the flip gate
        // either: the person has said the back is in frame, so it is.
        if (manualRequested) {
            manualRequested = false
            backArmed = true
            captureSide(frame)
            return
        }

        val guide = guide
        val quality = withContext(analysisContext) { evaluator.quality(frame, documentType, guide) }
        if (finished || cancelled) return

        if (!backArmed) {
            if (!quality.documentDetected || backArmDeadline?.hasPassedNow() == true) {
                backArmed = true
            }
            return
        }

        if (!shouldCapture(quality)) return
        captureSide(frame)
    }

    /** Whether this frame should be taken, updating the guidance shown either way. */
    private fun shouldCapture(quality: CaptureQuality): Boolean {
        return when (val decision = analyzer.evaluate(quality)) {
            is CaptureDecision.Capture -> dwellElapsed()
            is CaptureDecision.Guide -> {
                dwellStart = null
                _state.update { it.copy(guidance = decision.hint, holdProgress = 0f) }
                false
            }
        }
    }

    /**
     * Runs the hold-still timer, reporting progress as it goes.
     *
     * The analyzer's frame streak already proves the document is framed; this is
     * the second half of the same idea in wall-clock terms, so that a burst of
     * good frames during a fast pan is not enough on its own.
     */
    private fun dwellElapsed(): Boolean {
        val start = dwellStart ?: timeSource.markNow().also { dwellStart = it }
        val elapsed = start.elapsedNow()
        val progress = (elapsed / tunables.holdStillDuration).coerceIn(0.0, 1.0).toFloat()
        _state.update { it.copy(guidance = CaptureGuidance.HOLD_STEADY, holdProgress = progress) }
        return elapsed >= tunables.holdStillDuration
    }

    private suspend fun captureSide(streamed: CameraFrame) {
        // A failed shutter is not a failed capture: the analysis frame in hand
        // was good enough to fire on, so it stands in rather than throwing away
        // everything the person just did.
        val still = try {
            controller.captureStill()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            streamed
        }

        val image = try {
            withContext(analysisContext) { encoder.encode(still) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(
                Result.failure(
                    DeepIDVException.captureFailed("Unable to process the captured image.", e),
                ),
            )
            return
        }

        val isFinalSide = captureMode == CaptureMode.FRONT_ONLY ||
            _state.value.phase == Phase.CAPTURING_BACK

        if (!isFinalSide) {
            frontImage = image
            // Armed before the confirmation beat, not after: the grace period is
            // measured from the shutter, and the beat is part of it.
            backArmed = false
            backArmDeadline = timeSource.markNow() + tunables.flipGracePeriod
            confirmSideCaptured()
            _state.update { it.copy(phase = Phase.CAPTURING_BACK, guidance = null, holdProgress = 0f) }
            manualRequested = false
            dwellStart = null
            analyzer.reset()
            restartShutterTimer()
            return
        }

        shutterTimer?.cancel()
        shutterTimer = null
        confirmSideCaptured()
        _state.update {
            it.copy(
                phase = Phase.PROCESSING,
                guidance = null,
                manualShutterVisible = false,
                holdProgress = 0f,
            )
        }
        controller.stop()

        val front = frontImage ?: image
        val back = if (frontImage != null) image else null
        val output = try {
            complete(front, back, documentType)
        } catch (e: DeepIDVException) {
            finish(Result.failure(e))
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finish(Result.failure(DeepIDVException.captureFailed("Document capture failed.", e)))
            return
        }
        finish(Result.success(output))
    }

    /** Holds a confirmation on screen long enough to be read before moving on. */
    private suspend fun confirmSideCaptured() {
        _state.update { it.copy(showSideCaptured = true) }
        delay(tunables.sideCapturedDisplay)
        _state.update { it.copy(showSideCaptured = false) }
    }

    /**
     * Restarts the countdown to offering a manual shutter.
     *
     * Restarted rather than left running at the flip, because the back gets the
     * same patience the front did.
     */
    private fun restartShutterTimer() {
        shutterTimer?.cancel()
        _state.update { it.copy(manualShutterVisible = false) }
        shutterTimer = scope.launch {
            delay(tunables.autoCaptureTimeout)
            if (!finished) _state.update { it.copy(manualShutterVisible = true) }
        }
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
                    "Camera access is required to scan your document.",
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
    private fun finish(result: Result<Output>) {
        if (finished) return
        finished = true
        shutterTimer?.cancel()
        shutterTimer = null
        _state.update { it.copy(holdProgress = 0f, finished = true) }
        onResult(result)
    }
}
