package com.deepidv.ui.capture.document.classifier

import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.capture.image.StillCrop
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What one normal classifier call (never an upside-down probe) said about where
 * the card is: its box mapped into the upright camera frame ([ServerBoxes.toFrame]),
 * `null` when the answer had none (not present, no or malformed box, a failed
 * call, or a sent image whose size is unknown), the box's [score] and when the
 * answer was [receivedAt], on the capture's clock (seconds).
 */
internal class ServerBoxAnswer(val box: NormRect?, val score: Double?, val receivedAt: Double)

/** Whether a frame the on-device detector missed may be measured on the classifier's box, and if not, why. */
internal enum class ServerBoxStatus(val diagnosticName: String) {
    /** Fresh, confident and steady: the frame is measured on it. */
    USED("used"),

    /** The latest box arrived more than [ServerBoxes.SERVER_BOX_MAX_AGE_MS] ago. */
    STALE("stale"),

    /** The latest box scored under [ServerBoxes.MIN_SCORE], or had no score. */
    LOW_SCORE("low-score"),

    /**
     * Only one box so far, or it moved more than [ServerBoxes.SERVER_BOX_MAX_JITTER]
     * since the one before, or arrived more than [ServerBoxes.SERVER_BOX_MAX_PAIR_GAP_MS] after it.
     */
    UNSTEADY("unsteady"),

    /** No box to use: no answer yet, no card in the latest one, or the classifier is out of play. */
    UNUSED("unused"),
}

/** The classifier's say on where the card is, for a frame the on-device detector missed. [box] is set only when [status] is [ServerBoxStatus.USED]. */
internal data class ServerBoxReading(val status: ServerBoxStatus, val box: NormRect? = null) {
    companion object {
        val UNUSED = ServerBoxReading(ServerBoxStatus.UNUSED)
    }
}

/**
 * The classifier's card box as a stand-in for the on-device detector, which
 * often finds no edge all round a card held in a hand. iOS's Vision document
 * segmentation copes with the hand; the classifier's box is Android's
 * equivalent signal.
 */
internal object ServerBoxes {
    /** The lowest box score a frame is measured on. */
    const val MIN_SCORE: Double = 0.90

    /**
     * How long after it arrives a box still stands for the card. Answers come
     * about every 0.6–1 s, so a box must outlast a slow round trip.
     */
    const val SERVER_BOX_MAX_AGE_MS: Long = 1500

    /**
     * How far (normalised frame) two consecutive boxes' centres may lie apart and
     * still count as steady. Looser than the analyzer's frame-to-frame limit: it
     * spans the time between answers and the server's own box noise. Frames
     * measured on a server box skip the analyzer's jitter check; this pair check
     * is their steadiness.
     */
    const val SERVER_BOX_MAX_JITTER: Double = 0.06

    /** The longest time between two consecutive boxes for them to count as a steady pair. */
    const val SERVER_BOX_MAX_PAIR_GAP_MS: Long = 1500

    private const val MAX_AGE: Double = SERVER_BOX_MAX_AGE_MS / 1000.0
    private const val MAX_PAIR_GAP: Double = SERVER_BOX_MAX_PAIR_GAP_MS / 1000.0

    private const val EPSILON = 1e-9

    /**
     * [xyxy] (`[x0, y0, x1, y1]` in pixels of the image [sent]) in the upright
     * frame, normalised with a top-left origin and clamped to the frame: turned
     * back when the image was sent turned over, then placed in the crop it was
     * cut from. `null` when it can't be placed (no size or crop known, not four
     * finite numbers, a turn other than 0 or 180) or covers no area of the frame.
     */
    fun toFrame(xyxy: List<Double>, sent: SentImage): NormRect? {
        if (xyxy.size != 4 || xyxy.any { !it.isFinite() }) return null
        val crop = sent.crop ?: return null
        if (sent.width <= 0 || sent.height <= 0) return null
        val width = sent.width.toDouble()
        val height = sent.height.toDouble()
        var x0 = min(xyxy[0], xyxy[2])
        var y0 = min(xyxy[1], xyxy[3])
        var x1 = max(xyxy[0], xyxy[2])
        var y1 = max(xyxy[1], xyxy[3])
        when (StillCrop.normalised(sent.rotation)) {
            0 -> Unit
            180 -> {
                // x → W − x, y → H − y; the corners swap.
                val left = width - x1
                val top = height - y1
                x1 = width - x0
                y1 = height - y0
                x0 = left
                y0 = top
            }
            else -> return null
        }
        val rect = NormRect(
            left = (crop.left + x0 / width * crop.width).coerceIn(0.0, 1.0),
            top = (crop.top + y0 / height * crop.height).coerceIn(0.0, 1.0),
            right = (crop.left + x1 / width * crop.width).coerceIn(0.0, 1.0),
            bottom = (crop.top + y1 / height * crop.height).coerceIn(0.0, 1.0),
        )
        return if (rect.width > 0 && rect.height > 0) rect else null
    }

    /**
     * Whether a frame at [now] may be measured on [latest], the latest normal
     * answer's box: it must be there, fresh ([SERVER_BOX_MAX_AGE_MS]), confident
     * ([MIN_SCORE]) and steady — [previous], the answer just before it, a
     * confident box too, no more than [SERVER_BOX_MAX_PAIR_GAP_MS] earlier, with
     * centres within [SERVER_BOX_MAX_JITTER]. A box repeated between answers
     * would read as perfectly still, so steadiness is judged across answers
     * instead of frame to frame.
     */
    fun read(latest: ServerBoxAnswer?, previous: ServerBoxAnswer?, now: Double): ServerBoxReading {
        val box = latest?.box ?: return ServerBoxReading.UNUSED
        if (now - latest.receivedAt > MAX_AGE + EPSILON) return ServerBoxReading(ServerBoxStatus.STALE)
        if (!confident(latest)) return ServerBoxReading(ServerBoxStatus.LOW_SCORE)
        val before = previous?.box
        if (
            before == null || !confident(previous) ||
            latest.receivedAt - previous.receivedAt > MAX_PAIR_GAP + EPSILON ||
            distance(before, box) > SERVER_BOX_MAX_JITTER + EPSILON
        ) {
            return ServerBoxReading(ServerBoxStatus.UNSTEADY)
        }
        return ServerBoxReading(ServerBoxStatus.USED, box)
    }

    private fun confident(answer: ServerBoxAnswer): Boolean = (answer.score ?: 0.0) >= MIN_SCORE - EPSILON

    /** Between the centres of [a] and [b], as the analyzer measures movement. */
    private fun distance(a: NormRect, b: NormRect): Double {
        val dx = a.centerX - b.centerX
        val dy = a.centerY - b.centerY
        return sqrt(dx * dx + dy * dy)
    }
}

/**
 * The latest normal answer's card box and the one before it, which
 * [ServerBoxes.read] judges: kept by each side's calls (the front's
 * [DocumentClassifierScanner], the back's [PresenceScanner]).
 */
internal class ServerBoxTrack(
    /**
     * Whether a box counts only on an answer that says a card is present: the
     * front's rule. The back's presence calls pass `false`: licence backs often
     * come back `present=no` with the same confident, steady box as the
     * `present=yes` answers around them, so there the box's score
     * ([ServerBoxes.MIN_SCORE]) decides alone.
     */
    private val requirePresent: Boolean = true,
) {
    private var latest: ServerBoxAnswer? = null
    private var previous: ServerBoxAnswer? = null

    /**
     * Keeps [response]'s card box, mapped into the frame through [sent], as the
     * latest; the one it replaces is what its steadiness is judged against. An
     * answer with no card, or a failed call, is kept too, as no box: it breaks
     * the run.
     */
    fun record(response: DetectResponse, sent: SentImage, now: Double) {
        val box = (response as? DetectResponse.Answer)?.answer?.takeIf { it.present || !requirePresent }?.box
        previous = latest
        latest = ServerBoxAnswer(box?.let { ServerBoxes.toFrame(it.xyxy, sent) }, box?.score, now)
    }

    /** [ServerBoxes.read] on the kept pair at [now]. */
    fun read(now: Double): ServerBoxReading = ServerBoxes.read(latest, previous, now)

    fun clear() {
        latest = null
        previous = null
    }
}

/**
 * Where a side's calls keep the classifier's card box, for frames the on-device
 * detector misses. The card back's is a [PresenceScanner]. Confined to the
 * capture model's scope; never throws but cancellation.
 */
internal interface ServerBoxSource {
    /** Offered every frame of the side; may send it (only the box of the answer is kept). */
    fun observe(frame: CameraFrame, quality: CaptureQuality, now: Double)

    /** The box for a frame at [now], as [DocumentClassifying.serverBox]. */
    fun serverBox(now: Double): ServerBoxReading

    /** The side is over: no more calls, and no box. */
    fun stop()
}
