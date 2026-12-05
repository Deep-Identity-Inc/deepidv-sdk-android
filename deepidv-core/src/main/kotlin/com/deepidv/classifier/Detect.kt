package com.deepidv.classifier

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import kotlin.time.Duration

/**
 * One frame for the document classifier.
 *
 * [imageB64] is the JPEG, base64-encoded, with no `data:` prefix. [scanId] joins
 * a capture's frames in the classifier's logs (see [ScanId]). [frame] is the
 * frame's number in the scan, left out on an upside-down probe, which is no frame
 * of the scan. [method] is the [DocumentGroup.wireValue] the user picked, when
 * there is one.
 */
@InternalDeepIDVApi
data class DetectRequest(
    val imageB64: String,
    val scanId: String,
    val frame: Int? = null,
    val method: String? = null,
)

/** One answer from the document classifier for one frame. */
@InternalDeepIDVApi
data class DetectAnswer(
    /** Whether a card is in the frame at all. */
    val present: Boolean,
    val box: Box? = null,
    val documentType: DocumentTypeGuess? = null,
    val modelVersion: String? = null,
) {
    /** The card's bounding box, in the pixels of the image that was sent. */
    data class Box(
        /** `[x0, y0, x1, y1]`. */
        val xyxy: List<Double>,
        val score: Double? = null,
    )

    /** One ranked guess at the document class. On the wire it is a pair: `["class_id", 0.81]`. */
    data class Candidate(val id: String, val confidence: Double)

    /** The classifier's view of which document this is. */
    data class DocumentTypeGuess(
        /** The class the classifier names, or `null` when it isn't sure enough to. */
        val id: String? = null,
        val confidence: Double = 0.0,
        /** Up to three guesses, best first. Present even when [id] is `null`. */
        val top3: List<Candidate> = emptyList(),
    )

    /** The best guess, if any. */
    val top: Candidate? get() = documentType?.top3?.firstOrNull()
}

/** Why a classifier call failed, and what the scan should do about it. */
@InternalDeepIDVApi
data class DetectFailure(
    /** The HTTP status, or `0` for a network error or timeout. */
    val status: Int,
    val reason: Reason,
) {
    sealed interface Reason {
        /**
         * The classifier isn't available for this session (not enabled, unknown
         * or finished session, bad key). Switch it off for the session, silently.
         */
        data object Unavailable : Reason

        /** Too many calls or the classifier is busy: back off. */
        data class RateLimited(val retryAfter: Duration?) : Reason

        /** Anything else, including network errors and timeouts. Counts toward fail-over. */
        data object Failed : Reason
    }

    internal companion object {
        /** Classifies an SDK error. A cancellation must be handled before this. */
        fun from(error: DeepIDVException): DetectFailure {
            val reason = when (error.kind) {
                DeepIDVException.Kind.AUTHENTICATION,
                DeepIDVException.Kind.AUTHORIZATION,
                DeepIDVException.Kind.NOT_FOUND,
                DeepIDVException.Kind.CONFLICT,
                -> Reason.Unavailable
                DeepIDVException.Kind.RATE_LIMIT -> Reason.RateLimited(error.retryAfter)
                else -> Reason.Failed
            }
            return DetectFailure(error.status ?: 0, reason)
        }
    }
}

/** What came back for one frame. */
@InternalDeepIDVApi
sealed interface DetectResponse {
    data class Answer(val answer: DetectAnswer) : DetectResponse
    data class Failure(val failure: DetectFailure) : DetectResponse

    /** The form the scan rules read. */
    val outcome: DetectOutcome
        get() = when (this) {
            is Answer -> DetectOutcome.Answer(answer)
            is Failure -> DetectOutcome.Failure(failure.status)
        }
}

/** What came back for one frame: an answer, or the HTTP status of a failed call. */
@InternalDeepIDVApi
sealed interface DetectOutcome {
    data class Answer(override val answer: DetectAnswer) : DetectOutcome

    /** A failed call. [status] is `0` for a network error or timeout. */
    data class Failure(val status: Int) : DetectOutcome {
        override val answer: DetectAnswer? get() = null
    }

    val answer: DetectAnswer?
}
