package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi

/**
 * Catches a card held upside down.
 *
 * An upside-down card reaches the classifier upside down and is never confirmed:
 * it scores low, often for some wrong class. So once a card has been in frame for
 * [STUCK_DELAY] with no type confirmed, a frame is also sent turned by
 * [PROBE_ROTATION], at most once every [PROBE_INTERVAL]. A probe that is clearly a
 * known card the right way up, on [FLIP_PROBES] probes in a row, sets [flip]: the
 * scan turns every later frame, and the photo, the other way. A probe that only
 * beats the normal frames holds capture and asks the user to turn the card.
 *
 * A card the right way up that isn't confirmed for another reason already scores
 * well for its class, and its probe scores about the same, since some cards look
 * much alike either way up. So a probe naming the class the normal frames name must
 * beat them by [SAME_CLASS_MARGIN].
 *
 * A probe's answer is never voted on or captured from. Clock-free, as
 * [ClassifierScanPolicy] is; mutable, and the scanner replaces it with a fresh
 * instance on flip.
 */
@InternalDeepIDVApi
class WrongWayDetector {
    /** One normal frame's best guess. */
    data class Sample(
        val time: Double,
        val confidence: Double,
        /** The best guess's class. */
        val id: String? = null,
    )

    /** The class a strong probe named, and how many strong probes in a row named it. */
    data class Pending(val id: String, val probes: Int)

    /** When the current run of unconfirmed frames with a card began, or `null`. */
    var stuckSince: Double? = null
        private set

    /** That run's best-guess confidences, the last [RECENT_WINDOW] of them. */
    var recent: List<Sample> = emptyList()

    /** Ask the user to turn the card. */
    var shown: Boolean = false
        private set

    /** The class a strong probe named, and how many strong probes in a row named it. */
    var pending: Pending? = null
        private set

    /** [FLIP_PROBES] strong probes agreed: turn the scan the other way. */
    var flip: Boolean = false
        private set

    /** When the last probe was answered (or failed), or `null`. */
    var lastProbeAt: Double? = null
        private set

    /** A copy of this detector's state. */
    fun copy(): WrongWayDetector {
        val other = WrongWayDetector()
        other.stuckSince = stuckSince
        other.recent = recent
        other.shown = shown
        other.pending = pending
        other.flip = flip
        other.lastProbeAt = lastProbeAt
        return other
    }

    /** Whether auto-capture must wait: the turn-the-card note shows, or a flip waits for its next probe. */
    val holdsCapture: Boolean get() = shown || pending != null

    /** The mean best-guess confidence of the recent normal frames, or 0. */
    val recentMean: Double
        get() = if (recent.isEmpty()) 0.0 else recent.sumOf { it.confidence } / recent.size

    /** Whether the answer at [now] should also get a probe. */
    fun probeDue(now: Double): Boolean {
        if (pending != null) return true
        val since = stuckSince ?: return false
        if (!(now - since >= STUCK_DELAY - EPSILON)) return false
        val last = lastProbeAt ?: return true
        return now - last >= PROBE_INTERVAL - EPSILON
    }

    /**
     * Records a normal frame's answer at [now]. A frame without a card, or a
     * [confirmed] type, ends the run. By default a frame counts as confirmed when it
     * reaches its floor; the scan passes the real verdict, because one upside-down
     * frame can reach the floor without confirming anything.
     */
    fun recordFrame(outcome: DetectOutcome, confirmed: Boolean? = null, now: Double) {
        val reading = Reading.of(outcome) ?: return
        val isConfirmed = confirmed ?: reachesFloor(outcome)
        if (!reading.box || isConfirmed) {
            if (stuckSince != null || shown || pending != null) reset()
            return
        }
        recent = (recent + Sample(now, reading.confidence, reading.id)).filter { it.time >= now - RECENT_WINDOW }
        if (stuckSince == null) stuckSince = now
    }

    /** Whether a probe's answer clearly beats the normal frames. */
    fun probeBeats(outcome: DetectOutcome): Boolean {
        val reading = Reading.of(outcome) ?: return false
        return reading.confidence >= PROBE_MIN_CONFIDENCE && beatsRecent(reading)
    }

    /** Whether a probe's answer is a known document the right way up, clearly enough to flip the scan. */
    fun probeFlips(outcome: DetectOutcome): Boolean {
        val reading = Reading.of(outcome) ?: return false
        val id = reading.id ?: return false
        return DocumentClassCatalog.kind(id) != null &&
            reading.confidence >= FLIP_MIN_CONFIDENCE && beatsRecent(reading)
    }

    /**
     * Records a probe's answer at [now]. A strong probe counts towards a flip for the
     * same class as the last; any other drops a pending flip and shows the note while
     * it beats the normal frames. A failed probe only counts for the schedule.
     */
    fun recordProbe(outcome: DetectOutcome, now: Double) {
        val flips = probeFlips(outcome)
        val beats = probeBeats(outcome)
        lastProbeAt = now
        val reading = Reading.of(outcome) ?: return
        val id = reading.id
        if (flips && id != null) {
            val current = pending
            val probes = if (current?.id == id) current.probes + 1 else 1
            shown = false
            if (probes >= FLIP_PROBES) {
                flip = true
                pending = null
            } else {
                pending = Pending(id, probes)
            }
            return
        }
        pending = null
        shown = beats
    }

    private fun reset() {
        stuckSince = null
        recent = emptyList()
        shown = false
        pending = null
        flip = false
        lastProbeAt = null
    }

    /**
     * Whether a probe's best guess beats the recent normal frames, by
     * [SAME_CLASS_MARGIN] over those that name its class.
     */
    private fun beatsRecent(reading: Reading): Boolean {
        if (!(reading.confidence > recentMean)) return false
        val same = recent.filter { it.id != null && it.id == reading.id }
        if (same.isEmpty()) return true
        val mean = same.sumOf { it.confidence } / same.size
        return reading.confidence >= mean + SAME_CLASS_MARGIN - EPSILON
    }

    /** One answer's card box and best guess; `null` for a failed call, which says nothing. */
    private class Reading(val box: Boolean, val id: String?, val confidence: Double) {
        companion object {
            fun of(outcome: DetectOutcome): Reading? {
                val answer = outcome.answer ?: return null
                return Reading(answer.box != null, answer.top?.id, answer.top?.confidence ?: 0.0)
            }
        }
    }

    companion object {
        /** How long a card must be in frame unconfirmed before probing starts. */
        const val STUCK_DELAY = 1.0

        /** At most one probe this often; while a flip waits for its second probe, one with every answer. */
        const val PROBE_INTERVAL = 1.0

        /** The best-guess confidence a probe needs to ask the user to turn the card. */
        const val PROBE_MIN_CONFIDENCE = ClassifierVotes.NAMED_FLOOR

        /** The best-guess confidence a probe needs to flip the scan. */
        const val FLIP_MIN_CONFIDENCE = 0.75

        /** How far a probe must beat the recent normal frames that name its own class. */
        const val SAME_CLASS_MARGIN = 0.15

        /** Probes in a row, naming the same class, that flip the scan. */
        const val FLIP_PROBES = 2

        /** The normal frames a probe is compared with: those of the last few seconds. */
        const val RECENT_WINDOW = 3.0

        /**
         * How far a probe frame is turned, in degrees. Frames reach the classifier
         * upright for the device, so the wrong way is a half turn.
         */
        const val PROBE_ROTATION = 180

        private const val EPSILON = 1e-9

        /** Whether one answer's best guess reaches its class's vote floor. */
        fun reachesFloor(outcome: DetectOutcome): Boolean {
            val reading = Reading.of(outcome) ?: return false
            val id = reading.id ?: return false
            return reading.confidence >= ClassifierVotes.floor(id)
        }
    }
}
