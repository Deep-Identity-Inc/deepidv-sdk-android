package com.deepidv.ui.capture.document.classifier

import android.util.Log
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectPacing
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.NormRect
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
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
 * The card back's calls to the classifier, in a presence-only mode: the same
 * detect endpoint, crop and pacing as the front's [DocumentClassifierScanner],
 * but only the answer's card box is kept ([ServerBoxTrack]: a box scored at
 * least [ServerBoxes.MIN_SCORE] counts even on a `present=no` answer), for back frames the
 * on-device detector misses. A thin scanner of its own rather than a mode of the
 * front's, so the back can never reach the front's scan rules, upside-down
 * probes, kept frames or report.
 *
 * The class is ignored: no verdict, no guidance, no probe. Nothing is recorded
 * in the session's [availability] (which decides whether the front's
 * classification is sent), only read: a session the classifier is unavailable
 * to makes no calls. It can only ever add a box, never hold capture back: a
 * refusal or three failed calls in a row just stop the calls.
 *
 * At most one call in flight, at least [DetectPacing.MINIMUM_INTERVAL] apart,
 * with [DetectPacing]'s backoff. Confined to [scope] (Main in production); image
 * work runs in [workContext]. Its calls run in a child [SupervisorJob] of
 * [scope]: [stop] cancels them, and no answer that lands after it is kept.
 */
internal class PresenceScanner(
    private val detector: DetectSending,
    private val imaging: ClassifierImaging,
    private val availability: ClassifierAvailability,
    scope: CoroutineScope,
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private val clock: () -> Double,
    /** The back's own scan id, so its frames never mix with the front's. */
    private val scanId: String,
    private val debugEnabled: () -> Boolean = { Log.isLoggable(LOG_TAG, Log.DEBUG) },
    private val debug: (String) -> Unit = { Log.d(LOG_TAG, it) },
) : ServerBoxSource {

    private val job = SupervisorJob(scope.coroutineContext[Job])

    /** Anything its work throws besides cancellation only stops the calls. */
    private val work = CoroutineScope(scope.coroutineContext + job + CoroutineExceptionHandler { _, _ -> off = true })

    private val pacing = DetectPacing()
    /** Any confident box counts, whatever the answer's `present` says ([ServerBoxTrack.requirePresent]). */
    private val boxes = ServerBoxTrack(requirePresent = false)
    private var call: Job? = null
    private var nextCallAt = 0.0
    private var frameNumber = 0
    private var failuresInARow = 0

    /** Stopped, refused, or failed too often: no more calls, and no box. */
    private var off = false

    private val inPlay: Boolean
        get() = !off && availability.state != ClassifierAvailability.State.UNAVAILABLE

    override fun observe(frame: CameraFrame, quality: CaptureQuality, now: Double) {
        if (!inPlay) return
        val color = frame.color ?: return
        if ((call == null || call?.isActive != true) && now >= nextCallAt - EPSILON) send(color, quality.boundingBox, now)
    }

    override fun serverBox(now: Double): ServerBoxReading =
        if (inPlay) boxes.read(now) else ServerBoxReading.UNUSED

    override fun stop() {
        off = true
        call = null
        boxes.clear()
        job.cancel()
    }

    /** Waits for the call in flight. For tests. */
    suspend fun settle() {
        call?.join()
    }

    private fun send(color: ColorFrame, box: NormRect?, startedAt: Double) {
        frameNumber += 1
        val number = frameNumber
        call = work.launch {
            val self = currentCoroutineContext()[Job]
            try {
                // Never turned: the box is placed in the frame whichever way up the card is held.
                val prepared = withContext(workContext) { imaging.prepare(color, box) }
                val image = prepared?.let { withContext(workContext) { imaging.detectImage(it, 0) } }
                if (prepared == null || image == null) {
                    nextCallAt = clock() + MINIMUM_INTERVAL
                    return@launch
                }
                val sent = withContext(workContext) { imaging.sentImage(prepared, color, box, 0) }
                // No document type: only whether, and where, a card is.
                val response = detect(DetectRequest(image, scanId, frame = number, method = null))
                ensureActive()
                if (off) return@launch
                handle(response, sent, startedAt, number)
            } finally {
                if (call === self) call = null
            }
        }
    }

    private fun handle(response: DetectResponse, sent: SentImage, startedAt: Double, number: Int) {
        val now = clock()
        pacing.record(response)
        nextCallAt = now + pacing.wait((now - startedAt).seconds).toDouble(DurationUnit.SECONDS)
        boxes.record(response, sent, now)
        when (response) {
            is DetectResponse.Answer -> failuresInARow = 0
            is DetectResponse.Failure -> {
                failuresInARow += 1
                if (response.failure.reason == DetectFailure.Reason.Unavailable || failuresInARow >= FAILURE_LIMIT) off = true
            }
        }
        if (debugEnabled()) {
            debug(DetectDiagnostics.describe("back#" + number, response, sent) + " | " + DetectDiagnostics.presenceOnly(serverBox(now).status))
        }
    }

    /** The classifier's answer; a call that throws anything but cancellation counts as a failed call. */
    private suspend fun detect(request: DetectRequest): DetectResponse = try {
        detector.detect(request)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed))
    }

    private companion object {
        const val LOG_TAG = "DeepIDV"
        const val EPSILON = 1e-9

        /** Failed calls in a row after which the back stops asking. */
        const val FAILURE_LIMIT = 3
        val MINIMUM_INTERVAL: Double = DetectPacing.MINIMUM_INTERVAL.toDouble(DurationUnit.SECONDS)
    }
}
