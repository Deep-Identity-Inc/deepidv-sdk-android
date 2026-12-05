package com.deepidv.ui.capture.document

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The thresholds and timings document auto-capture runs on.
 *
 * Gathered into one type so a test can loosen a single gate without reaching
 * into the analyzer, and so the numbers sit somewhere a person can read them
 * instead of scattered as literals through the state machine.
 */
internal data class DocumentCaptureTunables(
    /** Smallest share of the frame width a document may span. */
    val minFillRatio: Double = 0.55,
    /**
     * How much of the on-screen frame's width the card must cover to be close
     * enough. The frame can be drawn smaller than [minFillRatio] of the camera's
     * view (it is on a tablet); this keeps "fill the frame" achievable there.
     */
    val guideFillShare: Double = 0.75,
    /** How far the measured aspect may sit from a target and still count. */
    val aspectTolerance: Double = 0.22,
    /** Focus floor. Below this the frame is treated as blurred. */
    val minSharpness: Double = 150.0,
    /** Largest share of the document that may be blown out by reflections. */
    val maxGlareRatio: Double = 0.08,
    /** Consecutive passing frames required before the hold-still timer starts. */
    val stabilityFrameCount: Int = 3,
    /** How long a good frame must stay good before the shutter fires. */
    val holdStillDuration: Duration = 2.seconds,
    /** How far the document's centre may drift between frames without resetting. */
    val maxCenterJitter: Double = 0.02,
    /** After the front is captured, how long before the back arms regardless. */
    val flipGracePeriod: Duration = 2.seconds,
    /**
     * How long after a document is first seen on a side the manual shutter is
     * offered: counted from the first sighting on the side, so time spent finding
     * the card doesn't push people to the shutter while auto-capture still works.
     */
    val autoCaptureTimeout: Duration = 8.seconds,
    /** The manual shutter shows this long into a side at the latest, card or not. */
    val manualShutterCeiling: Duration = 15.seconds,
    /** How long the captured-side confirmation stays on screen. */
    val sideCapturedDisplay: Duration = 900.milliseconds,
    /** How long the done screen stays up after the last side is captured. */
    val doneDisplay: Duration = 1.4.seconds,
    /**
     * The hold before auto-capture once the document classifier says go: shorter
     * than [holdStillDuration] because the classifier has already watched the card.
     */
    val classifierHoldDuration: Duration = 1.2.seconds,
    /**
     * How long the on-device checks may pass with no classifier answer at all
     * before this side gives up on the classifier.
     */
    val classifierWaitLimit: Duration = 4.seconds,
    /**
     * With the classifier's capture rules, a card back or a passport page (which
     * the classifier never sees) is captured once the on-device checks have held
     * this long.
     */
    val steadyCaptureDuration: Duration = 1.5.seconds,
    /**
     * With the classifier's capture rules, the moment of capture waits briefly for
     * a frame at least this fraction as sharp as the sharpest of the last
     * [sharpnessWindow], so the still is not taken mid-movement.
     */
    val relativeSharpnessFloor: Double = 0.6,
    /** The stretch of recent frames (with a document) the sharpness is compared with. */
    val sharpnessWindow: Duration = 2.seconds,
    /** The longest capture waits for a sharper frame once everything else is ready. */
    val sharpnessWaitLimit: Duration = 0.8.seconds,
)
