package com.deepidv.ui.liveness.clip

/**
 * The replay clip's playback clock: camera timestamps in, presentation times out.
 *
 * Steady capture keeps its real spacing, but any gap longer than [MAX_GAP_US]
 * collapses to it, so a delivery stall never becomes a frozen stretch of
 * video. Every step is at least [MIN_TICK_US], so a repeated or backwards
 * camera timestamp still gives the encoder a strictly increasing time.
 * Ported from iOS `LivenessClipRecorder` (`maxGap` 0.1 s, `minTick` 1/600 s).
 *
 * Not thread-safe; the recorder drives it from a single drain at a time.
 */
internal class ClipClock {

    private var previousNanos = 0L
    private var clipUs = -1L

    /** The presentation time in microseconds for a frame captured at [timestampNanos]. */
    fun next(timestampNanos: Long): Long {
        clipUs = if (clipUs < 0) {
            0L
        } else {
            val deltaUs = (timestampNanos - previousNanos) / 1_000
            clipUs + deltaUs.coerceIn(MIN_TICK_US, MAX_GAP_US)
        }
        previousNanos = timestampNanos
        return clipUs
    }

    companion object {
        /** iOS `maxGap`: 0.1 s. */
        const val MAX_GAP_US = 100_000L

        /** iOS `minTick`: 1/600 s, rounded up to whole microseconds. */
        const val MIN_TICK_US = 1_667L
    }
}
