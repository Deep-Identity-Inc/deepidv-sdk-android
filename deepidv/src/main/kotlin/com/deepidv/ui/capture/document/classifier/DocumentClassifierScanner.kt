package com.deepidv.ui.capture.document.classifier

import android.util.Log
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.BufferedFrame
import com.deepidv.classifier.CaptureFramePicker
import com.deepidv.classifier.CaptureTrigger
import com.deepidv.classifier.ClassifierScanPolicy
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectPacing
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.classifier.DocumentClassCatalog
import com.deepidv.classifier.DocumentGroup
import com.deepidv.classifier.FrameLog
import com.deepidv.classifier.ScanDecision
import com.deepidv.classifier.ScanId
import com.deepidv.classifier.TierCaptureClassification
import com.deepidv.classifier.WrongWayDetector
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.CaptureGuidance
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.capture.image.StillCrop
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sends one frame to the classifier. The seam that lets the scanner run against
 * scripted answers in tests; in production, `DetectSending(detectClient::detect)`.
 * Throws only [CancellationException].
 */
internal fun interface DetectSending {
    suspend fun detect(request: DetectRequest): DetectResponse
}

/**
 * Runs the document classifier alongside the on-device checks for one card
 * front or passport photo page. The port of iOS's `DocumentClassifierScanner`.
 *
 * The capture model offers it every frame. Only frames that carry a colour copy
 * are sent or kept (the document camera attaches one at most every 200 ms). At
 * most one call is in flight, at least half a second apart, with backoff after
 * failures. Each answer steps the scan rules ([ClassifierScanPolicy]) and, on a
 * card, the upside-down check ([WrongWayDetector]). A passport pick is never
 * probed upside down: the page is captured once good and steady. Meanwhile a few
 * recent frames are kept as candidates for the photo.
 *
 * It can only ever hold capture back for a while, never block it: it switches
 * itself off for the side after three failed calls in a row, when the on-device
 * checks have passed for [waitLimit] seconds with no answer at all, or when its
 * own work throws, and for the session when the classifier isn't available to it.
 *
 * Confined to [scope] (Main in production), like the capture model, which passes
 * its own [clock] readings as `now`. Image work runs in [workContext]. Its calls
 * run in a child [SupervisorJob] of [scope]: [stop] cancels them, and no answer
 * that lands after it is applied.
 */
internal class DocumentClassifierScanner(
    documentType: DocumentType,
    sessionId: String,
    private val detector: DetectSending,
    private val imaging: ClassifierImaging,
    private val availability: ClassifierAvailability,
    scope: CoroutineScope,
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private val waitLimit: Double = 4.0,
    private val clock: () -> Double,
    private val scanId: String = ScanId.make(sessionId),
    /** Where the fail-over warning goes; Logcat in production, a list in tests. */
    private val warn: (String) -> Unit = { Log.w(LOG_TAG, it) },
    /**
     * Whether the debug log is on: `Log.isLoggable("DeepIDV", DEBUG)` in
     * production. Off, no debug line is built.
     */
    private val debugEnabled: () -> Boolean = { Log.isLoggable(LOG_TAG, Log.DEBUG) },
    /** Where debug lines go; Logcat in production. */
    private val debug: (String) -> Unit = { Log.d(LOG_TAG, it) },
) : DocumentClassifying {

    private val picked: DocumentGroup? = DocumentClassCatalog.groupFor(documentType)
    private val health = DocumentClassCatalog.healthPolicy(documentType)
    private val method: String? = picked?.wireValue

    private val job = SupervisorJob(scope.coroutineContext[Job])

    /**
     * Where the calls, probes and frame copies run. Anything one of them throws
     * besides cancellation (image work or a rule with a bug) lands in the
     * handler, never in the host app: the classifier is switched off for the
     * side and capture carries on with the on-device checks.
     */
    private val work = CoroutineScope(
        scope.coroutineContext + job + CoroutineExceptionHandler { _, error -> failOver(error) },
    )

    private var policy = ClassifierScanPolicy(picked, health)
    private var wrongWay = WrongWayDetector()
    private val pacing = DetectPacing()
    private val frames = FrameLog(clock())

    /** Degrees every frame, and the photo, is turned: 180 once the card was found upside down. */
    var rotation: Int = 0
        private set

    private var frameNumber = 0
    private var call: Job? = null

    /**
     * The wrong-way probe in flight. It runs beside the normal calls, so checking
     * for an upside-down card never holds up reading a right-way one.
     */
    private var probeCall: Job? = null
    private var nextCallAt = 0.0
    private var failedOver = false
    private var gaveUpWaiting = false
    private var answered = false
    private var stopped = false
    private var visionReadySince: Double? = null
    private var lastStep: ClassifierScanPolicy.Step? = null

    /** The latest confirmed type the sticky document still agrees with. */
    private var confirmed: ClassifierScanPolicy.Confirmed? = null

    /** Kept frames, oldest first, at most [CaptureFramePicker.CAPACITY]. */
    private val ring = mutableListOf<BufferedFrame<FileInput>>()

    /** The capture frame on screen, which kept frames are cut to. */
    private var window: GuideRect? = null
    private val keeping = mutableMapOf<Int, Job>()
    private var keepCount = 0
    private var lastKeptAt: Double? = null

    /** The upright size of the video frames, which the photo is scored against. */
    private var frameSize: Pair<Int, Int>? = null

    /**
     * The card box of the latest normal answer and of the one before it, mapped
     * into the frame, for frames the on-device detector misses. Probes never
     * set them; turning the scan over clears them.
     */
    private var latestBox: ServerBoxAnswer? = null
    private var previousBox: ServerBoxAnswer? = null

    /**
     * The classifier's box the latest frame was measured on, or `null` when the
     * detector measured it: the still is then scored inside the same box, so it
     * and the kept frames compete on the same area.
     */
    private var captureServerBox: NormRect? = null

    /** Whether the classifier still has a say on this side. */
    val isActive: Boolean get() = inPlay

    private val inPlay: Boolean
        get() = !stopped && !failedOver && !gaveUpWaiting &&
            availability.state != ClassifierAvailability.State.UNAVAILABLE

    // DocumentClassifying

    override fun observe(frame: CameraFrame, quality: CaptureQuality, framed: Boolean, visionReady: Boolean, now: Double) {
        captureServerBox = if (quality.measuredOnServerBox) quality.boundingBox else null
        if (!inPlay) return
        visionReadySince = if (visionReady) visionReadySince ?: now else null
        val since = visionReadySince
        if (!answered && since != null && now - since >= waitLimit - EPSILON) {
            log("no classifier answer after ${waitLimit}s; on-device only")
            gaveUpWaiting = true
            call?.cancel()
            return
        }
        val color = frame.color ?: return
        keep(color, quality, now)
        if (idle(call) && now >= nextCallAt - EPSILON) send(color, quality, framed, now)
    }

    override fun verdict(now: Double): ClassifierVerdict {
        if (!inPlay) return ClassifierVerdict.Off
        val step = lastStep ?: return ClassifierVerdict.Hold(CaptureGuidance.Connecting)
        if (step.shown == ClassifierScanPolicy.Shown.HEALTH_CARD) return ClassifierVerdict.Block(CaptureGuidance.HealthCard)
        if (wrongWay.shown) return ClassifierVerdict.Hold(CaptureGuidance.WrongWay)
        if (wrongWay.pending != null) return ClassifierVerdict.Hold(CaptureGuidance.Identifying)
        if (policy.state.hold != null) return ClassifierVerdict.Go
        val kind = step.mismatch?.let { DocumentClassCatalog.kind(it.id) }
        if (kind != null) return ClassifierVerdict.Hold(CaptureGuidance.OtherDocument(kind))
        return ClassifierVerdict.Hold(CaptureGuidance.Identifying)
    }

    override suspend fun frontCaptured(photo: FileInput, manual: Boolean, now: Double): ClassifiedFront {
        val classification = currentClassification(manual)
        val kept = ring.toList()
        stop()

        val pick = CaptureFramePicker.pick(
            kept,
            now,
            if (manual) CaptureFramePicker.SHUTTER_WINDOW else CaptureFramePicker.CAPTURE_WINDOW,
        )
        var main = photo
        val spares = pick.extras.map { it.frame }.toMutableList()
        val best = pick.main
        if (best != null) {
            val (width, height) = frameSize ?: (0 to 0)
            val window = window
            val scoredIn = captureServerBox
            val stillSharpness = withContext(workContext) { imaging.sharpness(photo, width, height, window, scoredIn) }
            if (CaptureFramePicker.prefersKeptFrame(stillSharpness, best.sharpness)) {
                main = best.frame
            } else {
                spares.add(0, best.frame)
            }
        }
        var extras = if (availability.sendsExtraFrames) spares.take(CaptureFramePicker.EXTRA_COUNT) else emptyList()

        if (rotation == 180) {
            val originals = listOf(main) + extras
            val turned = withContext(workContext) { originals.map { imaging.turnedOver(it) ?: it } }
            main = turned[0]
            extras = turned.drop(1)
        }
        return ClassifiedFront(main, FrontCaptureReport(classification, extras))
    }

    override val shownDocument: ShownDocument?
        get() {
            if (!inPlay) return null
            val chip = lastStep?.chip ?: return null
            return ShownDocument(chip.doc.id, confirmed = !chip.pending)
        }

    override fun serverBox(now: Double): ServerBoxReading {
        if (!inPlay) return ServerBoxReading.UNUSED
        return ServerBoxes.read(latestBox, previousBox, now)
    }

    override fun windowChanged(window: GuideRect) {
        this.window = window
    }

    override fun stop() {
        stopped = true
        call = null
        probeCall = null
        latestBox = null
        previousBox = null
        job.cancel()
        // No copy of the card outlives the scan; a copy still being made is
        // cancelled above and never lands (`keep` checks `stopped`).
        ring.clear()
    }

    /** Whether a copy of the card is still held: never once the scan has stopped. */
    internal val holdsImages: Boolean get() = ring.isNotEmpty()

    /** Waits for the call, the probe and the frame copies in flight. For tests. */
    suspend fun settle() {
        while (true) {
            val pending = (listOfNotNull(call, probeCall) + keeping.values).firstOrNull { !it.isCompleted } ?: return
            pending.join()
        }
    }

    // Calls

    private fun send(color: ColorFrame, quality: CaptureQuality, frameGood: Boolean, startedAt: Double) {
        frameNumber += 1
        val number = frameNumber
        val sentRotation = rotation
        val box = quality.boundingBox
        call = work.launch {
            val self = currentCoroutineContext()[Job]
            try {
                val prepared = withContext(workContext) { imaging.prepare(color, box) }
                val image = prepared?.let { withContext(workContext) { imaging.detectImage(it, sentRotation) } }
                if (prepared == null || image == null) {
                    nextCallAt = clock() + MINIMUM_INTERVAL
                    return@launch
                }
                // Where the answer's box is placed in the frame; no string is built here.
                val sent = withContext(workContext) { sentImage(prepared, color, box, sentRotation) }
                val response = detect(DetectRequest(image, scanId, frame = number, method = method))
                ensureActive()
                if (!inPlay) return@launch
                // A probe turned the scan while this frame was out: its answer is for
                // the old way round, so it says nothing now.
                if (rotation != sentRotation) return@launch
                handle(response, quality, frameGood, startedAt, number, sent, logs = debugEnabled())
                if (inPlay && picked != DocumentGroup.PASSPORT && idle(probeCall) && wrongWay.probeDue(clock())) {
                    startProbe(prepared)
                }
            } finally {
                if (call === self) call = null
            }
        }
    }

    private fun handle(
        response: DetectResponse,
        quality: CaptureQuality,
        frameGood: Boolean,
        startedAt: Double,
        number: Int,
        sent: SentImage,
        logs: Boolean,
    ) {
        availability.record(response)
        val now = clock()
        pacing.record(response)
        nextCallAt = now + pacing.wait((now - startedAt).seconds).inSeconds
        if (availability.state == ClassifierAvailability.State.UNAVAILABLE) {
            if (logs) debug(DetectDiagnostics.describe("#$number", response, sent) + " | used: classifier unavailable")
            log("classifier unavailable for this session; on-device only")
            return
        }
        if (response is DetectResponse.Answer) answered = true
        recordBox(response, sent, now)

        val outcome = response.outcome
        val step = policy.step(outcome, frameGood, now, wrongWay = wrongWay.holdsCapture)
        lastStep = step
        val decision = policy.lastDecision
        if (decision != null) {
            val classified = decision.key == ScanDecision.Key.CLASSIFIED
            wrongWay.recordFrame(outcome, confirmed = classified, now = now)
            frames.add(decision, now, rotation, quality.boxArea, quality.edgeMargin)
            if (step.state.doc == null) {
                confirmed = null
            } else if (classified && decision.doc?.id == step.state.doc?.id) {
                confirmed = policy.confirmed(decision, captureRotation = rotation)
            }
        }
        if (logs) {
            val boxStatus = ServerBoxes.read(latestBox, previousBox, now).status
            debug(
                DetectDiagnostics.describe("#$number", response, sent) + " | " +
                    DetectDiagnostics.used(frameGood, decision, step, policy.state.hold != null, wrongWay.shown, boxStatus),
            )
        }
        step.fallback?.let { reason ->
            log("$reason; on-device only for this side")
            failedOver = true
        }
    }

    /**
     * Keeps a normal answer's card box, mapped into the frame, as the latest; the
     * one it replaces is what its steadiness is judged against. An answer with
     * no card, or a failed call, is kept too, as no box: it breaks the run.
     */
    private fun recordBox(response: DetectResponse, sent: SentImage, now: Double) {
        val box = (response as? DetectResponse.Answer)?.answer?.takeIf { it.present }?.box
        previousBox = latestBox
        latestBox = ServerBoxAnswer(box?.let { ServerBoxes.toFrame(it.xyxy, sent) }, box?.score, now)
    }

    /**
     * What a call sends: the image's size, the space the answer's box is in,
     * where it was cut from and how it was turned. Places the box in the frame,
     * and describes the call in the debug log.
     */
    private fun sentImage(prepared: PreparedFrame, color: ColorFrame, box: NormRect?, rotation: Int): SentImage {
        val (width, height) = imaging.imageSize(prepared) ?: (0 to 0)
        val (uprightWidth, uprightHeight) = StillCrop.uprightSize(color.width, color.height, color.rotationDegrees)
        val aspect = if (uprightHeight > 0) uprightWidth.toDouble() / uprightHeight else 1.0
        return SentImage(width, height, ClassifierImages.cropRect(box, aspect), rotation)
    }

    /** Sends the same frame turned the other way, to catch a card held upside down. */
    private fun startProbe(prepared: PreparedFrame) {
        probeCall = work.launch {
            val self = currentCoroutineContext()[Job]
            try {
                probe(prepared)
            } finally {
                if (probeCall === self) probeCall = null
            }
        }
    }

    private suspend fun probe(prepared: PreparedFrame) {
        val sentRotation = rotation
        val turned = (rotation + WrongWayDetector.PROBE_ROTATION) % 360
        val image = withContext(workContext) { imaging.detectImage(prepared, turned) } ?: return
        val response = detect(DetectRequest(image, scanId, method = method))
        if (debugEnabled()) {
            val (width, height) = imaging.imageSize(prepared) ?: (0 to 0)
            val sent = SentImage(width, height, crop = null, rotation = turned)
            debug(DetectDiagnostics.describe("probe", response, sent) + " | used: wrong-way probe")
        }
        currentCoroutineContext().ensureActive()
        if (!inPlay || rotation != sentRotation) return
        availability.record(response)
        val now = clock()
        pacing.record(response)
        // Only a backoff (a rate limit, a failing gateway) slows the normal calls.
        if (pacing.backoff > Duration.ZERO) nextCallAt = maxOf(nextCallAt, now + pacing.backoff.inSeconds)
        wrongWay.recordProbe(response.outcome, now)
        frames.addProbe(response.outcome, now, turned)
        if (wrongWay.flip) {
            log("card is upside down; turning frames and photo by $turned")
            rotation = turned
            // Boxes from before the turn were measured the other way up.
            latestBox = null
            previousBox = null
            wrongWay = WrongWayDetector()
            policy = ClassifierScanPolicy(picked, health)
            lastStep = null
            confirmed = null
        }
    }

    /** Switches the classifier off for the side after [error] escaped its work. */
    private fun failOver(error: Throwable) {
        if (failedOver) return
        // The class name only: an exception's message can carry what was on the card.
        val line = "Document classifier work failed (${error.javaClass.name}); on-device only for this side."
        log(line)
        warn(line)
        failedOver = true
    }

    /** The classifier's answer; a call that throws anything but cancellation counts as a failed call. */
    private suspend fun detect(request: DetectRequest): DetectResponse = try {
        detector.detect(request)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed))
    }

    // Photo

    /**
     * What is reported with the photo: only a confirmed type, and only once the
     * classifier has answered in this session and is still in play.
     */
    private fun currentClassification(manual: Boolean): TierCaptureClassification? {
        if (!inPlay || availability.state != ClassifierAvailability.State.AVAILABLE) return null
        val confirmed = confirmed ?: return null
        return TierCaptureClassification.from(
            confirmed,
            if (manual) CaptureTrigger.MANUAL else CaptureTrigger.AUTO,
            frames.frames,
        )
    }

    /**
     * Keeps a copy of the frame, every [CaptureFramePicker.INTERVAL], as a
     * candidate photo. At most [CaptureFramePicker.CAPACITY] copies are made at
     * once, as no more are ever kept.
     */
    private fun keep(color: ColorFrame, quality: CaptureQuality, now: Double) {
        if (!quality.documentDetected) return
        val last = lastKeptAt
        if (last != null && now - last < CaptureFramePicker.INTERVAL - EPSILON) return
        if (keeping.size >= CaptureFramePicker.CAPACITY) return
        lastKeptAt = now
        frameSize = StillCrop.uprightSize(color.width, color.height, color.rotationDegrees)
        val window = window
        val sharpness = quality.sharpness
        keepCount += 1
        val id = keepCount
        val copy = work.launch {
            try {
                val kept = withContext(workContext) { imaging.keptFrame(color, window) }
                if (kept == null || stopped) return@launch
                ring.add(BufferedFrame(now, kept, sharpness))
                ring.sortBy { it.time }
                while (ring.size > CaptureFramePicker.CAPACITY) ring.removeAt(0)
            } finally {
                keeping.remove(id)
            }
        }
        // An immediate dispatcher may already have run it to the end.
        if (!copy.isCompleted) keeping[id] = copy
    }

    private fun log(message: String) {
        if (debugEnabled()) debug(message)
    }

    private companion object {
        const val LOG_TAG = "DeepIDV"
        const val EPSILON = 1e-9
        val MINIMUM_INTERVAL: Double = DetectPacing.MINIMUM_INTERVAL.inSeconds

        /** Whether no call is in flight on [job]. */
        fun idle(job: Job?): Boolean = job == null || !job.isActive

        val Duration.inSeconds: Double get() = toDouble(DurationUnit.SECONDS)
    }
}
