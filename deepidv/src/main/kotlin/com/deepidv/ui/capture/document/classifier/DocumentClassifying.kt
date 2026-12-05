package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.document.CaptureGuidance
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.workflow.steps.FrontCaptureReport

/** The document classifier's say on the current frame of a card front. */
internal sealed interface ClassifierVerdict {
    /**
     * Not in play for this side: capture runs on the on-device checks alone,
     * exactly as without a classifier.
     */
    data object Off : ClassifierVerdict

    /** Hold auto-capture. Shows [guidance] when the on-device checks have nothing to say. */
    data class Hold(val guidance: CaptureGuidance) : ClassifierVerdict

    /** Hold auto-capture and show [guidance] over everything else. */
    data class Block(val guidance: CaptureGuidance) : ClassifierVerdict

    /** The classifier is satisfied: capture once the on-device checks have held for the classifier hold. */
    data object Go : ClassifierVerdict
}

/**
 * What a card-front photo becomes once the classifier has had its say: the
 * photo to upload (the still, or a sharper kept frame, turned the right way up
 * when the card was held upside down) and Phase 3's report.
 */
internal data class ClassifiedFront(val photo: FileInput, val report: FrontCaptureReport)

/** The document the capture screen names while scanning. */
internal data class ShownDocument(
    /** The classifier's class id. */
    val id: String,
    /** Confirmed, or only a first guess. */
    val confirmed: Boolean,
)

/**
 * The classifier as the capture model sees it, for one card front.
 *
 * Every call but [frontCaptured] is synchronous and cheap: the network and image
 * work happen inside the implementation, off the capture model's thread.
 * Confined to the capture model's scope, like the model.
 *
 * Never throws anything but [kotlinx.coroutines.CancellationException], from
 * its calls or from the work it starts in the model's scope: a classifier that
 * fails switches itself off ([ClassifierVerdict.Off]) and capture carries on
 * with the on-device checks. The model still guards [frontCaptured], keeping
 * the still with an empty report if it throws.
 */
internal interface DocumentClassifying {
    /**
     * Called on every frame of the front. [framed]: the card is in position (seen,
     * close enough, the right shape, no glare), which is what lets an answer vote.
     * [visionReady]: every on-device gate passed, steadiness and sharpness too.
     */
    fun observe(frame: CameraFrame, quality: CaptureQuality, framed: Boolean, visionReady: Boolean, now: Double)

    /** The classifier's say at [now]. */
    fun verdict(now: Double): ClassifierVerdict

    /**
     * The front photo was taken. [photo] is the upright still as
     * `DocumentStillEncoder` encoded it, cut to the capture frame.
     */
    suspend fun frontCaptured(photo: FileInput, manual: Boolean, now: Double): ClassifiedFront

    /** The capture ended without a photo; stop any work in flight. */
    fun stop()

    /** Where the capture frame is drawn on screen; kept frames are cut to it. */
    fun windowChanged(window: GuideRect) {}

    /** The document the classifier names for the screen, or `null`. */
    val shownDocument: ShownDocument? get() = null

    /**
     * The classifier's latest card box for a frame at [now] that the on-device
     * detector found nothing in, and whether it may stand in for the detector:
     * only a fresh, confident box from a normal call, steady against the answer
     * before ([ServerBoxes.read]). [ServerBoxReading.UNUSED] while the classifier
     * is out of play.
     */
    fun serverBox(now: Double): ServerBoxReading = ServerBoxReading.UNUSED

    /**
     * Where the card back's presence-only calls keep the classifier's box, for
     * back frames the on-device detector misses; `null` for none. Asked once, at
     * the flip. The back never classifies: its answers only ever add a box.
     */
    fun backBoxes(): ServerBoxSource? = null
}
