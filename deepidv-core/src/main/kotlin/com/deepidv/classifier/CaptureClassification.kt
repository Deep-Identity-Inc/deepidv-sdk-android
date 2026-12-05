package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi
import com.deepidv.SessionUploadSlot
import kotlin.math.roundToLong

/** Which of a session's documents a capture belongs to. */
@InternalDeepIDVApi
enum class DocumentTier(val wireValue: String, val frontSlot: SessionUploadSlot) {
    PRIMARY("primary", SessionUploadSlot.ID_FRONT),
    SECONDARY("secondary", SessionUploadSlot.SECONDARY_ID_FRONT),
    TERTIARY("tertiary", SessionUploadSlot.TERTIARY_ID_FRONT),
}

/**
 * How far the confirmed type was trusted: the classifier's own, or our vote by
 * its strength.
 */
@InternalDeepIDVApi
enum class CaptureTrust(val wireValue: String) {
    API("api"),
    STRONG_VOTE("strong_vote"),
    MARGIN_VOTE("margin_vote"),
    WEAK_VOTE("weak_vote"),
    ;

    companion object {
        /** The classifier's own type is trusted as [API]; a vote by its strength. */
        fun of(source: TypeSource, strength: TypeStrength): CaptureTrust = when (source) {
            TypeSource.API -> API
            TypeSource.VOTE -> when (strength) {
                TypeStrength.STRONG -> STRONG_VOTE
                TypeStrength.MARGIN -> MARGIN_VOTE
                TypeStrength.WEAK -> WEAK_VOTE
            }
        }
    }
}

/** How the photo was taken. */
@InternalDeepIDVApi
enum class CaptureTrigger(val wireValue: String) {
    AUTO("auto"),
    MANUAL("manual"),
}

/**
 * One frame the classifier judged, for review only (never shown). Every field is
 * sent, `null` when it has no value.
 */
@InternalDeepIDVApi
data class FrameDiagnostic(
    /** Milliseconds into the scan. */
    val t: Int,
    /** Degrees the frame was turned before it was sent. */
    val rot: Int,
    val top1: String?,
    val conf: Double?,
    val margin: Double?,
    /** The card's share of the frame, from the on-device check. */
    val area: Double?,
    /** The card's distance from the frame edge, from the on-device check. */
    val edge: Double?,
    val decision: String,
) {
    companion object {
        /** The decision name logged for an upside-down probe. */
        const val PROBE_DECISION = "wrong_way_probe"

        /** Rounds to 3 decimals, as the server stores it. `null` or non-finite gives `null`. */
        fun round3(value: Double?): Double? {
            if (value == null || !value.isFinite()) return null
            return (value * 1000).roundToLong() / 1000.0
        }
    }
}

/**
 * The frames judged in one camera run, keeping the last
 * [TierCaptureClassification.FRAME_LOG_CAPACITY]. A retake or the next side starts
 * a new log.
 */
@InternalDeepIDVApi
class FrameLog(val startedAt: Double) {
    private val log = mutableListOf<FrameDiagnostic>()

    val frames: List<FrameDiagnostic> get() = log.toList()

    /** Logs an answered frame. A failed call is not a judged frame. */
    fun add(decision: ScanDecision, now: Double, rotation: Int, area: Double? = null, edge: Double? = null) {
        if (decision.key == ScanDecision.Key.ERROR) return
        append(decision.answer, now, rotation, area, edge, decision.key.diagnosticName)
    }

    /** Logs an answered upside-down probe. */
    fun addProbe(outcome: DetectOutcome, now: Double, rotation: Int) {
        val answer = outcome.answer ?: return
        append(answer, now, rotation, null, null, FrameDiagnostic.PROBE_DECISION)
    }

    private fun append(
        answer: DetectAnswer?,
        now: Double,
        rotation: Int,
        area: Double?,
        edge: Double?,
        decision: String,
    ) {
        val top3 = answer?.documentType?.top3 ?: emptyList()
        val first = top3.firstOrNull()
        val second = if (top3.size > 1) top3[1].confidence else 0.0
        log.add(
            FrameDiagnostic(
                t = maxOf(0L, ((now - startedAt) * 1000).roundToLong()).toInt(),
                rot = rotation,
                top1 = first?.id,
                conf = FrameDiagnostic.round3(first?.confidence),
                margin = first?.let { FrameDiagnostic.round3(it.confidence - second) },
                area = FrameDiagnostic.round3(area),
                edge = FrameDiagnostic.round3(edge),
                decision = decision,
            ),
        )
        while (log.size > TierCaptureClassification.FRAME_LOG_CAPACITY) log.removeAt(0)
    }
}

/** What the classifier had confirmed when one tier's front was photographed. */
@InternalDeepIDVApi
data class TierCaptureClassification(
    val documentType: String,
    val trust: CaptureTrust,
    /** 0..1. */
    val confidence: Double,
    /** At most 3, best first. */
    val top3: List<DetectAnswer.Candidate>,
    /** 0..5: frames of the vote window that agreed. */
    val votes: Int,
    val captureMode: CaptureTrigger,
    val modelVersion: String?,
    /** 0 or 180. */
    val captureRotation: Int,
    /** The last frames judged before the photo; left out of the JSON when there are none. */
    val frames: List<FrameDiagnostic> = emptyList(),
) {
    companion object {
        /** Frames from the device are always upright, so there's no forced turn. */
        const val ORIENTATION_MODE = "none"

        /** How many judged frames are kept, the most recent ones. */
        const val FRAME_LOG_CAPACITY = 12

        /** Clamps confidence (and each top3 confidence) to 0..1, NaN to 0 as iOS; votes to 0..5, top3 to 3, frames to the last 12. */
        fun of(
            documentType: String,
            trust: CaptureTrust,
            confidence: Double,
            top3: List<DetectAnswer.Candidate>,
            votes: Int,
            captureMode: CaptureTrigger,
            modelVersion: String?,
            captureRotation: Int,
            frames: List<FrameDiagnostic> = emptyList(),
        ): TierCaptureClassification = TierCaptureClassification(
            documentType = documentType,
            trust = trust,
            confidence = clampUnit(confidence),
            top3 = top3.take(3).map { it.copy(confidence = clampUnit(it.confidence)) },
            votes = votes.coerceIn(0, 5),
            captureMode = captureMode,
            modelVersion = modelVersion,
            captureRotation = captureRotation,
            frames = frames.takeLast(FRAME_LOG_CAPACITY),
        )

        /** The classification to send for a confirmed type; clamped by [of]. */
        fun from(
            confirmed: ClassifierScanPolicy.Confirmed,
            captureMode: CaptureTrigger,
            frames: List<FrameDiagnostic> = emptyList(),
        ): TierCaptureClassification = of(
            documentType = confirmed.id,
            trust = CaptureTrust.of(confirmed.source, confirmed.strength),
            confidence = confirmed.confidence,
            top3 = confirmed.top3,
            votes = confirmed.votes,
            captureMode = captureMode,
            modelVersion = confirmed.modelVersion,
            captureRotation = confirmed.captureRotation,
            frames = frames,
        )

        /** iOS `min(1, max(0, x))`: NaN becomes 0, so the JSON encoder never sees a non-finite number. */
        private fun clampUnit(x: Double): Double = if (x.isNaN()) 0.0 else x.coerceIn(0.0, 1.0)
    }
}

/**
 * The `capture_classification` field of an ID-step submission, keyed by tier.
 *
 * Only fronts with a confirmed type are recorded. An untyped or mismatched front,
 * or one taken after the classifier switched off, removes its tier, so a retake
 * never carries a stale classification. A back leaves its tier alone.
 */
@InternalDeepIDVApi
data class CaptureClassificationPayload(
    val tiers: Map<DocumentTier, TierCaptureClassification> = emptyMap(),
) {
    val isEmpty: Boolean get() = tiers.isEmpty()

    /** Records one tier's front capture: its classification, or `null` for none. */
    fun recordFront(
        tier: DocumentTier,
        classification: TierCaptureClassification?,
    ): CaptureClassificationPayload = CaptureClassificationPayload(
        if (classification == null) tiers - tier else tiers + (tier to classification),
    )

    /**
     * The field to send: the tiers whose front photo is in [uploads], or `null`
     * when there are none, so the field is left out.
     */
    fun sent(uploads: Map<SessionUploadSlot, String>): CaptureClassificationPayload? {
        val kept = tiers.filterKeys { it.frontSlot in uploads }
        return if (kept.isEmpty()) null else CaptureClassificationPayload(kept)
    }
}

/**
 * The upload slot of one extra frame of a tier's front. Kept apart from
 * [SessionUploadSlot], so it never shows up in a submission's `uploads`.
 */
@InternalDeepIDVApi
enum class ExtraFrameSlot(val wireValue: String, val tier: DocumentTier) {
    ID_FRONT_1("id_front_extra_1", DocumentTier.PRIMARY),
    ID_FRONT_2("id_front_extra_2", DocumentTier.PRIMARY),
    SECONDARY_ID_FRONT_1("secondary_id_front_extra_1", DocumentTier.SECONDARY),
    SECONDARY_ID_FRONT_2("secondary_id_front_extra_2", DocumentTier.SECONDARY),
    TERTIARY_ID_FRONT_1("tertiary_id_front_extra_1", DocumentTier.TERTIARY),
    TERTIARY_ID_FRONT_2("tertiary_id_front_extra_2", DocumentTier.TERTIARY),
    ;

    companion object {
        /** The [number]th (1 or 2) extra frame of [tier]'s front, or `null` for any other number. */
        fun of(tier: DocumentTier, number: Int): ExtraFrameSlot? =
            entries.firstOrNull { it.tier == tier && it.wireValue == "${tier.frontSlot.wireValue}_extra_$number" }
    }
}
