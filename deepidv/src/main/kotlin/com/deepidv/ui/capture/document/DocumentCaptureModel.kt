package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.MonotonicSeconds
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.document.classifier.ServerBoxReading
import com.deepidv.ui.capture.document.classifier.ServerBoxSource
import com.deepidv.ui.capture.document.classifier.ServerBoxStatus
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.capture.image.DocumentStillEncoding
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The document capture state machine. iOS `DocumentCaptureModel`.
 *
 * Plain Kotlin on purpose — no Android import, no Compose import, no view. The
 * camera, the measuring and the encoding all arrive as interfaces, so the whole
 * of the interesting behaviour (when the shutter fires, what happens at the
 * flip, what a denied permission does) runs on a JVM against a scripted stream
 * and a virtual clock.
 *
 * Confined to [scope] (the main thread in production), like iOS's `@MainActor`
 * model: only the per-frame measuring and the encoding hop to [analysisContext].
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
    private val encoder: DocumentStillEncoding,
    private val authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
    private val tunables: DocumentCaptureTunables = DocumentCaptureTunables(),
    /**
     * The document classifier for card fronts and passport pages, or `null` for
     * the on-device checks only.
     */
    private val classifier: DocumentClassifying? = null,
    /**
     * The session captures by the classifier's rules (ID capture v2): blur never
     * holds a frame back on any side, and a back or a passport page is captured
     * once steady for [DocumentCaptureTunables.steadyCaptureDuration]. Always on
     * when there is a [classifier].
     */
    usesClassifierRules: Boolean = false,
    /**
     * Told about every front photo, with what the classifier made of it: once per
     * front, with an empty report when there is no classifier.
     */
    private val onFrontCaptured: ((FrontCaptureReport) -> Unit)? = null,
    /** Measures the hold-still dwell and the manual-shutter deadline. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /**
     * Seconds on a monotonic clock, for the stage presenter and the sharpness
     * window; the classifier scanner must be given the same clock.
     */
    private val clock: () -> Double = MonotonicSeconds,
    private val scope: CoroutineScope,
    /**
     * Where the per-frame measuring and the image encoding run. The screen passes
     * a background dispatcher so the edge scan never blocks the UI thread; tests
     * leave it empty so everything stays on the test scheduler.
     */
    private val analysisContext: CoroutineContext = EmptyCoroutineContext,
    /**
     * The debug log of each frame's gate state, shared with the [evaluator];
     * `null` (tests) for none. Costs one enabled check a frame while off.
     */
    private val diagnostics: CaptureDiagnostics? = null,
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

    /** Everything the capture screen draws from. */
    data class State(
        val phase: Phase = Phase.CAPTURING_FRONT,
        /**
         * The one instruction on screen. It follows [guidance] and the phase, but a
         * new stage only replaces the shown one once it has held for a moment
         * ([CaptureStagePresenter]), so a reading that changes frame to frame
         * doesn't flash.
         */
        val stage: CaptureStage = CaptureStage.FindDocument,
        /** The live hint for the current frame, or `null` once a side locks. */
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
        /** The document the classifier names on the front, for the screen's label. */
        val shownDocument: ShownDocument? = null,
        /** The photo just taken, shown in the frame while the side is confirmed. */
        val capturedPhoto: FileInput? = null,
    )

    /** One side or two. Taken from the document type unless the caller overrode it. */
    private val captureMode: CaptureMode = captureMode ?: documentType.captureMode

    private val usesClassifierRules: Boolean = usesClassifierRules || classifier != null

    private val analyzer = DocumentCaptureAnalyzer(documentType, tunables)
    private val stagePresenter = CaptureStagePresenter()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var captureJob: Job? = null
    private var manualShutterJob: Job? = null
    private var backArmJob: Job? = null
    private var finished = false
    private var cancelled = false
    private var manualRequested = false
    private var frontImage: FileInput? = null

    /** Whether the frame being captured was taken with the shutter button. */
    private var lastCaptureWasManual = false

    /** Whether the classifier has been told to stop: once, when the capture ends. */
    private var classifierStopped = false

    /**
     * The card back's presence-only calls to the classifier, from the flip on:
     * a box for back frames the detector misses, and nothing else. `null`
     * without a classifier, on the front, or when the classifier has none.
     */
    private var backBoxes: ServerBoxSource? = null

    /** When the document last became steady: the start of the hold-still dwell. */
    private var dwellStart: TimeMark? = null

    /** The classifier's verdict on the frame being decided, for the debug log. */
    private var lastVerdict: ClassifierVerdict? = null

    /** Recent sharpness scores of frames with a document on this side, on [clock]. */
    private val recentSharpness = ArrayList<Pair<Double, Double>>()

    /** When capture, otherwise ready, began waiting for a sharper frame, on [clock]. */
    private var sharpnessWaitSince: Double? = null

    /** Whether a document has been in view on this side yet. */
    private var documentSeenOnSide = false

    /** When the manual shutter is due to show. */
    private var shutterDeadline: TimeMark? = null

    /**
     * Whether the back is armed for capture. After the front is taken the camera
     * is still pointed at it, and without a gate the very next frame would be
     * captured as the back. The back arms once the document leaves the frame, or
     * when the flip's grace period runs out.
     */
    private var backArmed = false

    /** The capture frame drawn on screen, `null` until the screen reports it. */
    private var window: GuideRect? = null

    /**
     * The latest frame on this side carrying a colour image: the photo when the
     * shutter fails, since only some analysis frames carry colour.
     */
    private var lastColourFrame: CameraFrame? = null

    /**
     * Whether any of the applicant's images is still held: never once the result
     * is reported or the screen has gone.
     */
    internal val holdsCaptures: Boolean
        get() = frontImage != null || lastColourFrame != null || _state.value.capturedPhoto != null

    /** The document has a back to capture after the front. */
    val hasBack: Boolean get() = captureMode == CaptureMode.FRONT_AND_BACK

    /** The side being captured is the last one. */
    val isFinalSide: Boolean get() = _state.value.phase == Phase.CAPTURING_BACK || !hasBack

    /** What the screen is capturing, for its wording ([DocumentCaptureCopy.lines]). */
    val copyContext: DocumentCaptureCopy.Context
        get() = DocumentCaptureCopy.Context(
            documentType = documentType,
            isBack = _state.value.phase == Phase.CAPTURING_BACK,
            isFinalSide = isFinalSide,
        )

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
     * While the back is waiting out the flip the press is held until it arms, so
     * the front still in view is not taken again as the back.
     */
    fun triggerManualCapture() {
        if (finished || cancelled) return
        manualRequested = true
    }

    /**
     * Where the capture frame is drawn, so "close enough" means filling it. The
     * preview fills the screen, cropping the camera's view to the screen's shape,
     * so the frame's share of the camera frame follows from both. The photo
     * uploaded is cut to the same frame. Takes effect from the next frame.
     */
    fun updateGuide(window: GuideRect) {
        val viewAspect = window.viewAspect
        if (!(window.width > 0f) || (viewAspect != null && !(viewAspect > 0f))) return
        this.window = window
        classifier?.windowChanged(window)
    }

    /** Ends the capture as a cancellation, which is not a failure. */
    fun cancel() {
        if (finished) return
        cancelled = true
        cancelManualShutterTimer()
        stopClassifier()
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
        manualShutterJob?.cancel()
        manualShutterJob = null
        backArmJob?.cancel()
        backArmJob = null
        captureJob?.cancel()
        captureJob = null
        stopClassifier()
        controller.stop()
        dropCaptures()
    }

    // Stage

    /** The stage the capture is in right now, before settling. */
    private fun currentStage(state: State): CaptureStage = when {
        state.phase == Phase.PROCESSING -> CaptureStage.Processing
        state.showSideCaptured -> CaptureStage.Captured
        state.phase == Phase.CAPTURING_BACK && !backArmed -> CaptureStage.Flip
        else -> state.guidance?.let(CaptureStage::of) ?: CaptureStage.FindDocument
    }

    /** Publishes [change], with the stage the presenter settles on for it. */
    private inline fun publish(change: (State) -> State) {
        val next = change(_state.value)
        _state.value = next.copy(stage = stagePresenter.update(currentStage(next), clock()))
    }

    // Capture loop

    private suspend fun captureLoop() {
        if (!ensureAuthorized()) return

        try {
            controller.start()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            finishCaptureFailed(e, "Unable to start the camera.")
            return
        }

        startManualShutterTimer()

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
        if (frame.color != null) lastColourFrame = frame

        // After the front is captured, hold off on the back until the person has
        // had a chance to flip, or the front still in view is captured again. Arm
        // early if the document leaves the frame.
        if (_state.value.phase == Phase.CAPTURING_BACK && !backArmed) {
            val quality = measure(frame)
            if (finished) return
            if (!quality.documentDetected) {
                backArmed = true
                backArmJob?.cancel()
                backArmJob = null
            }
            return
        }

        // The classifier looks at card fronts and passport pages: backs skip it,
        // and only ask it where the card is.
        val onBack = _state.value.phase == Phase.CAPTURING_BACK
        val sideClassifier = if (onBack) null else classifier
        if (!shouldCapture(frame, sideClassifier, if (onBack) backBoxes else null)) return
        captureSide(frame, sideClassifier)
    }

    private suspend fun measure(frame: CameraFrame): CaptureQuality =
        withContext(analysisContext) { evaluator.quality(frame, documentType) }

    /**
     * [measure], but a frame the evaluator finds no document in is measured on
     * [serverBox] (the classifier's card box, when it may stand in) instead:
     * fill, aspect, focus and glare read off this frame inside it, exactly as
     * for a detected document, and marked [CaptureQuality.measuredOnServerBox].
     * The on-device detection, when there is one, always wins. Without a box
     * this is [measure].
     */
    private suspend fun measure(frame: CameraFrame, serverBox: NormRect?): CaptureQuality =
        withContext(analysisContext) {
            val onDevice = evaluator.quality(frame, documentType)
            val luma = frame.luma
            if (onDevice.documentDetected || serverBox == null || luma == null) {
                onDevice
            } else {
                DetectorDocumentEvaluator.measure(luma, serverBox).copy(measuredOnServerBox = true)
            }
        }

    /**
     * Whether to capture this frame: an explicit manual request wins; otherwise
     * the analyzer's gates and the hold decide, and the guidance is published.
     *
     * With a [classifier] in play (this side's: never a card back), both must
     * agree: its verdict holds capture back (or blocks it, for a health card)
     * until it is satisfied, and the on-device gates must then pass on every
     * frame for the classifier hold. When it is off, the on-device logic runs
     * exactly as without it.
     *
     * On a card back, [backBoxes] (the presence-only calls) is offered every
     * frame and only ever supplies a box for a frame the detector misses: the
     * back's rules are otherwise exactly as without it.
     */
    private suspend fun shouldCapture(
        frame: CameraFrame,
        classifier: DocumentClassifying?,
        backBoxes: ServerBoxSource? = null,
    ): Boolean {
        if (manualRequested) {
            manualRequested = false
            lastCaptureWasManual = true
            return true
        }
        lastCaptureWasManual = false
        applyWindow(frame)
        diagnostics?.begin(clock())
        // Asked here, not by the evaluator: the classifier is confined to this
        // scope and the measuring runs off it. No classifier, no box.
        val serverBox = classifier?.serverBox(clock()) ?: backBoxes?.serverBox(clock())
        val quality = measure(frame, serverBox?.box)
        if (finished) return false
        backBoxes?.observe(frame, quality, clock())

        // With the classifier's rules, blur only shapes which frame becomes the
        // photo; without them, the blur gate stands as before.
        val checksSharpness = !usesClassifierRules
        val decision = analyzer.evaluate(quality, checksSharpness)
        lastVerdict = null
        val capture = decide(frame, classifier, quality, decision)
        if (diagnostics?.armed == true) {
            val state = _state.value
            diagnostics.reportFrame(
                quality, analyzer, tunables, checksSharpness, decision, lastVerdict,
                state.guidance, state.stage, state.holdProgress,
                serverBox = serverBoxStatus(serverBox, quality),
            )
        }
        return capture
    }

    /**
     * What the debug log says of the classifier's box for a frame: nothing when
     * it wasn't asked for or the detector found the document, otherwise whether
     * the frame was measured on it, or why not.
     */
    private fun serverBoxStatus(reading: ServerBoxReading?, quality: CaptureQuality): ServerBoxStatus? = when {
        reading == null -> null
        quality.measuredOnServerBox -> ServerBoxStatus.USED
        quality.documentDetected -> null
        reading.status == ServerBoxStatus.USED -> ServerBoxStatus.UNUSED // no luma plane to measure it on
        else -> reading.status
    }

    /** [shouldCapture] once the frame is measured and the analyzer has ruled on it. */
    private fun decide(
        frame: CameraFrame,
        classifier: DocumentClassifying?,
        quality: CaptureQuality,
        decision: CaptureDecision,
    ): Boolean {
        val now = clock()
        if (quality.documentDetected) {
            recentSharpness += now to quality.sharpness
            val window = tunables.sharpnessWindow.toDouble(DurationUnit.SECONDS)
            recentSharpness.removeAll { now - it.first > window + 1e-9 }
            if (!documentSeenOnSide) {
                documentSeenOnSide = true
                scheduleManualShutter(tunables.autoCaptureTimeout)
            }
        }
        if (classifier != null) {
            classifier.observe(
                frame,
                quality,
                framed = analyzer.isFramed(quality),
                visionReady = decision == CaptureDecision.Capture,
                now = now,
            )
            val named = classifier.shownDocument
            if (named != _state.value.shownDocument) publish { it.copy(shownDocument = named) }
            val verdict = classifier.verdict(now)
            lastVerdict = verdict
            when (verdict) {
                ClassifierVerdict.Off -> Unit
                is ClassifierVerdict.Block -> {
                    resetDwell(guidance = verdict.guidance)
                    return false
                }
                is ClassifierVerdict.Hold -> {
                    // The on-device hints come first: they're the ones the person can act on.
                    resetDwell(guidance = (decision as? CaptureDecision.Guide)?.hint ?: verdict.guidance)
                    return false
                }
                ClassifierVerdict.Go -> {
                    // A passport page has already been good for its steady time.
                    val hold = if (documentType == DocumentType.PASSPORT) Duration.ZERO else tunables.classifierHoldDuration
                    return dwell(decision, quality, hold)
                }
            }
        }

        // A back or a passport page under the classifier's rules: once steady.
        val steadyOnly = usesClassifierRules && (classifier == null || documentType == DocumentType.PASSPORT)
        return dwell(
            decision,
            quality,
            if (steadyOnly) tunables.steadyCaptureDuration else tunables.holdStillDuration,
        )
    }

    /**
     * Tells the analyzer how the drawn frame sits over this camera frame: the
     * fill that covers it, and whether the frames are turned from the screen.
     */
    private fun applyWindow(frame: CameraFrame) {
        val window = window ?: return
        val luma = frame.luma ?: return
        val viewAspect = window.viewAspect?.toDouble() ?: return
        val aspect = if (luma.height > 0) luma.width.toDouble() / luma.height else 0.0
        analyzer.guideFill = DocumentCaptureAnalyzer.guideFill(
            widthShare = window.width.toDouble(),
            screenAspect = viewAspect,
            frameAspect = aspect,
            share = tunables.guideFillShare,
        )
        analyzer.framesTurnedFromScreen = aspect > 0 && (aspect >= 1) != (viewAspect >= 1)
    }

    /** Starts the hold-still dwell over, showing [guidance]. */
    private fun resetDwell(guidance: CaptureGuidance) {
        dwellStart = null
        sharpnessWaitSince = null
        publish { it.copy(guidance = guidance, holdProgress = 0f) }
    }

    /**
     * The hold-still dwell: capture once the gates have passed on every frame for
     * [duration]. The elapsed time drives the screen's progress ring.
     */
    private fun dwell(decision: CaptureDecision, quality: CaptureQuality, duration: Duration): Boolean =
        when (decision) {
            is CaptureDecision.Capture -> {
                val start = dwellStart ?: timeSource.markNow().also { dwellStart = it }
                val elapsed = start.elapsedNow()
                val progress = minOf(1.0, elapsed / maxOf(1.milliseconds, duration))
                publish { it.copy(guidance = CaptureGuidance.HoldSteady, holdProgress = progress.toFloat()) }
                elapsed >= duration && sharpEnough(quality)
            }
            is CaptureDecision.Guide -> {
                // Moved or a gate failed: start the dwell over and show the hint.
                dwellStart = null
                sharpnessWaitSince = null
                publish { it.copy(guidance = decision.hint, holdProgress = 0f) }
                false
            }
        }

    /**
     * Under the classifier's rules, whether this frame is sharp enough to be the
     * moment of capture: at least [DocumentCaptureTunables.relativeSharpnessFloor]
     * of the sharpest recent frame, or once capture has waited
     * [DocumentCaptureTunables.sharpnessWaitLimit] for one.
     */
    private fun sharpEnough(quality: CaptureQuality): Boolean {
        if (!usesClassifierRules) return true
        val now = clock()
        // Swift's `max()`: a later value replaces the running one only when larger.
        val peak = recentSharpness.fold(recentSharpness.firstOrNull()?.second ?: 0.0) { peak, (_, value) ->
            if (peak < value) value else peak
        }
        if (quality.sharpness >= peak * tunables.relativeSharpnessFloor) {
            sharpnessWaitSince = null
            return true
        }
        val since = sharpnessWaitSince ?: now
        sharpnessWaitSince = since
        if (!(now - since >= tunables.sharpnessWaitLimit.toDouble(DurationUnit.SECONDS) - 1e-9)) return false
        sharpnessWaitSince = null
        return true
    }

    private suspend fun captureSide(streamed: CameraFrame, sideClassifier: DocumentClassifying?) {
        // The back is decided, by the gates or the shutter: its presence calls
        // are over, so none is left in flight through the photo and the upload.
        if (_state.value.phase == Phase.CAPTURING_BACK) stopBackBoxes()
        // A failed shutter is not a failed capture: the latest colour frame (or the
        // frame in hand) was good enough to fire on, so it stands in rather than
        // throwing away everything the person just did.
        val still = try {
            controller.captureStill()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An Error (out of memory, a bug) is not a failed shutter: it propagates.
            lastColourFrame ?: streamed
        }
        if (finished) return

        // Cutting and re-encoding a full-size photo takes a while: off the UI thread.
        val window = window
        val encoded = try {
            withContext(analysisContext) { encoder.encode(still, window) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finishCaptureFailed(e, "Unable to process the captured image.")
            return
        }
        if (finished) return

        val capturingBack = _state.value.phase == Phase.CAPTURING_BACK
        var photo = encoded
        if (!capturingBack) {
            // The classifier scores the encoded photo (upright, cut to the frame)
            // and may hand back a sharper kept frame, or the card turned upright.
            // It must never cost the person the photo: if it throws, the encoded
            // still goes on with an empty report (iOS's `??` fallback).
            val classified = try {
                sideClassifier?.frontCaptured(photo, manual = lastCaptureWasManual, now = clock())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (finished) return
            if (classified != null) photo = classified.photo
            onFrontCaptured?.invoke(classified?.report ?: FrontCaptureReport(null, emptyList()))
        }

        publish { it.copy(capturedPhoto = photo) }

        // The front of a two-sided document: confirm it, then move to the back.
        if (!capturingBack && hasBack) {
            frontImage = photo
            confirmSideCaptured(tunables.sideCapturedDisplay)
            if (finished) return
            backArmed = false
            manualRequested = false
            dwellStart = null
            sharpnessWaitSince = null
            recentSharpness.clear()
            lastColourFrame = null
            analyzer.reset()
            publish {
                it.copy(
                    phase = Phase.CAPTURING_BACK,
                    guidance = null,
                    shownDocument = null,
                    capturedPhoto = null,
                    holdProgress = 0f,
                )
            }
            backBoxes = backBoxesFor(classifier)
            startManualShutterTimer()
            startBackArmTimer()
            return
        }

        // The final side: a one-sided document's front, or a card's back.
        cancelManualShutterTimer()
        confirmSideCaptured(tunables.doneDisplay)
        if (finished) return
        submit(
            front = if (capturingBack) frontImage ?: photo else photo,
            back = if (capturingBack) photo else null,
        )
    }

    /** Hands the captured images to [complete] and reports its result. */
    private suspend fun submit(front: FileInput, back: FileInput?) {
        publish { it.copy(phase = Phase.PROCESSING) }
        controller.stop()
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

    /**
     * Holds the captured-side confirmation on screen for [duration], with the live
     * guidance and the dwell cleared so nothing competes with it.
     */
    private suspend fun confirmSideCaptured(duration: Duration) {
        dwellStart = null
        publish { it.copy(guidance = null, holdProgress = 0f, showSideCaptured = true) }
        delay(duration)
        publish { it.copy(showSideCaptured = false) }
    }

    // Manual shutter and back arming

    /**
     * (Re)starts a side's countdown to the manual shutter:
     * [DocumentCaptureTunables.manualShutterCeiling] at the latest, brought forward
     * to [DocumentCaptureTunables.autoCaptureTimeout] after the document first
     * comes into view.
     */
    private fun startManualShutterTimer() {
        cancelManualShutterTimer()
        documentSeenOnSide = false
        scheduleManualShutter(tunables.manualShutterCeiling)
    }

    /** Shows the manual shutter after [delay], unless it is already due sooner. */
    private fun scheduleManualShutter(delay: Duration) {
        if (_state.value.manualShutterVisible || finished) return
        val due = shutterDeadline
        if (due != null && -due.elapsedNow() <= delay) return
        shutterDeadline = timeSource.markNow() + delay
        manualShutterJob?.cancel()
        manualShutterJob = scope.launch {
            delay(delay)
            if (!finished) publish { it.copy(manualShutterVisible = true) }
        }
    }

    private fun cancelManualShutterTimer() {
        manualShutterJob?.cancel()
        manualShutterJob = null
        shutterDeadline = null
        publish { it.copy(manualShutterVisible = false) }
    }

    /**
     * Gives the person [DocumentCaptureTunables.flipGracePeriod] to turn the
     * document over before the back is armed. The loop also arms it early when
     * the document leaves the frame.
     */
    private fun startBackArmTimer() {
        backArmJob?.cancel()
        backArmJob = scope.launch {
            delay(tunables.flipGracePeriod)
            backArmed = true
        }
    }

    // Permission

    /** Returns whether the camera may be opened, reporting the refusal if not. */
    private suspend fun ensureAuthorized(): Boolean {
        val granted = when (authorizer.status()) {
            CameraAuthorizationStatus.AUTHORIZED -> true
            CameraAuthorizationStatus.NOT_DETERMINED -> requestOrDeny()
            CameraAuthorizationStatus.DENIED -> false
        }
        if (granted) return true

        publish { it.copy(permissionDenied = true) }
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

    // Completion

    /** Reports a [DeepIDVException] as it is, or wraps anything else as a capture failure. */
    private fun finishCaptureFailed(error: Throwable, fallbackMessage: String) {
        val failure = error as? DeepIDVException ?: DeepIDVException.captureFailed(fallbackMessage, error)
        finish(Result.failure(failure))
    }

    /**
     * Reports the outcome, at most once for the life of the model, with the
     * camera off: once the result is out the screen offers no Close, so nothing
     * else would turn it (and its privacy indicator) off. Stopping is idempotent.
     */
    private fun finish(result: Result<Output>) {
        if (finished) return
        finished = true
        stopClassifier()
        controller.stop()
        cancelManualShutterTimer()
        backArmJob?.cancel()
        backArmJob = null
        dropCaptures()
        publish { it.copy(holdProgress = 0f, finished = true) }
        onResult(result)
    }

    /** Tells the classifier the capture is over, the first time only. */
    private fun stopClassifier() {
        if (classifierStopped) return
        classifierStopped = true
        classifier?.stop()
        stopBackBoxes()
    }

    /** Stops the back's presence calls, cancelling any in flight; a late answer is never kept. */
    private fun stopBackBoxes() {
        backBoxes?.stop()
        backBoxes = null
    }

    /**
     * The back's presence-only calls, from [classifier]; `null` when it has
     * none, or when asking throws: the back then runs exactly as without them.
     */
    private fun backBoxesFor(classifier: DocumentClassifying?): ServerBoxSource? = try {
        if (classifierStopped) null else classifier?.backBoxes()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Lets go of every image of the applicant's document the model still holds. */
    private fun dropCaptures() {
        frontImage = null
        lastColourFrame = null
        recentSharpness.clear()
        if (_state.value.capturedPhoto != null) publish { it.copy(capturedPhoto = null) }
    }
}
