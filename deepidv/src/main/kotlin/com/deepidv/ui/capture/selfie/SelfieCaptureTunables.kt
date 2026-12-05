package com.deepidv.ui.capture.selfie

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The thresholds and timings selfie auto-capture runs on.
 *
 * The stability count is higher than the document flow's and there is no dwell
 * timer: a face never sits perfectly still, so stillness is judged by counting
 * good frames rather than by holding a clock.
 */
internal data class SelfieCaptureTunables(
    /** Smallest share of the frame width a face may span. */
    val minFaceWidthRatio: Double = 0.26,
    /** How far off-centre a face may sit and still count. */
    val maxCenterOffset: Double = 0.24,
    /** Consecutive passing frames required before the shutter fires. */
    val stabilityFrameCount: Int = 6,
    /**
     * A grace period before auto-capture may fire at all.
     *
     * The front camera's first frames arrive before exposure has settled, and
     * they are exactly the frames a person is most likely to already be framed
     * in — capturing one produces a dark, washed-out selfie.
     */
    val autoCaptureWarmup: Duration = 2.seconds,
    /** How long auto-capture gets before the manual shutter is offered. */
    val autoCaptureTimeout: Duration = 8.seconds,
    /**
     * How long the photo just taken stays frozen in the oval, with its tick,
     * before it is reported. Zero reports it at once.
     */
    val capturedDisplay: Duration = 900.milliseconds,
)
