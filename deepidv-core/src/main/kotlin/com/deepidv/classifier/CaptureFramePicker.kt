package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi
import kotlin.math.abs

/** One frame kept while a card front is scanned, with its sharpness. */
@InternalDeepIDVApi
data class BufferedFrame<T>(
    /** When it was kept, in seconds on the capture's clock. */
    val time: Double,
    val frame: T,
    /** Its sharpness score (higher is sharper), or `null` when it couldn't be scored. */
    val sharpness: Double?,
)

/**
 * Picks which recent frames go with a card-front photo.
 *
 * While a front is scanned, the camera keeps its last few frames. When the photo is
 * taken, the sharpest of them stands in for a blurry still, and the next sharpest,
 * spaced apart, go with the photo as extra frames for the server to read from if a
 * field on the photo is unreadable.
 */
@InternalDeepIDVApi
object CaptureFramePicker {
    /** How often a frame is kept. */
    const val INTERVAL = 0.25

    /** Frames kept, newest last: a little over the hold. */
    const val CAPACITY = 5

    /** Auto-capture looks back over the hold, the stretch the scan confirmed a good card in. */
    const val CAPTURE_WINDOW = 1.2

    /** The manual shutter looks back only this far: the photo is the moment it was pressed. */
    const val SHUTTER_WINDOW = 0.5

    /** Extra frames sent with a photo. */
    const val EXTRA_COUNT = 2

    /** Extras are at least this far from the photo and from each other: close frames share motion blur. */
    const val MINIMUM_GAP = 0.2

    /** JPEG quality (percent) for extra frames. */
    const val EXTRA_JPEG_QUALITY = 92

    /**
     * A kept frame replaces the full-resolution still only when it is at least this
     * many times sharper: the still's resolution is worth more for small print,
     * unless it was taken mid-movement.
     */
    const val STILL_REPLACEMENT_FACTOR = 1.5

    private const val EPSILON = 1e-9

    /** The best frame and the extras picked for a photo. */
    data class Pick<T>(val main: BufferedFrame<T>?, val extras: List<BufferedFrame<T>>)

    /**
     * The best frame and the extras among [frames] for a photo taken at [now].
     *
     * The best frame is the sharpest of the last [window] seconds (the newest on a
     * tie, and the newest when none is scored); the extras are the next sharpest,
     * each at least [MINIMUM_GAP] from the best frame and from each other.
     */
    fun <T> pick(frames: List<BufferedFrame<T>>, now: Double, window: Double = CAPTURE_WINDOW): Pick<T> {
        val ranked = frames
            .filter { now - it.time <= window + EPSILON }
            .sortedWith(
                compareByDescending<BufferedFrame<T>> { it.sharpness ?: -1.0 }.thenByDescending { it.time },
            )
        val main = ranked.firstOrNull() ?: return Pick(null, emptyList())
        val extras = mutableListOf<BufferedFrame<T>>()
        for (candidate in ranked.drop(1)) {
            if (extras.size >= EXTRA_COUNT) break
            val spaced = (listOf(main) + extras).all { abs(it.time - candidate.time) >= MINIMUM_GAP - EPSILON }
            if (spaced) extras.add(candidate)
        }
        return Pick(main, extras)
    }

    /**
     * Whether the sharpest kept frame should replace the still as the photo: only when
     * both were scored and the frame is at least [STILL_REPLACEMENT_FACTOR] times
     * sharper.
     */
    fun prefersKeptFrame(stillSharpness: Double?, keptSharpness: Double?): Boolean {
        if (stillSharpness == null || keptSharpness == null || stillSharpness < 0) return false
        return keptSharpness >= stillSharpness * STILL_REPLACEMENT_FACTOR
    }
}
