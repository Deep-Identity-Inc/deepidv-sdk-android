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
    /** How long auto-capture gets before the manual shutter is offered. */
    val autoCaptureTimeout: Duration = 8.seconds,
    /** How long the captured-side confirmation stays on screen. */
    val sideCapturedDisplay: Duration = 900.milliseconds,
)
