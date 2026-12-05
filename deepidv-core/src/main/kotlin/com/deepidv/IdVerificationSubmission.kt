package com.deepidv

import com.deepidv.classifier.CaptureClassificationPayload
import com.deepidv.classifier.ExtraFrameSlot

/**
 * The named places a session upload can go.
 *
 * A slot is claimed at most once per submission, which is why uploads are keyed
 * by slot rather than listed: two images competing for the same slot is not
 * something a caller can express.
 *
 * Not part of the supported surface; hidden for parity with iOS 1.3.0.
 */
@InternalDeepIDVApi
enum class SessionUploadSlot(@InternalDeepIDVApi val wireValue: String) {
    /** Front of the primary document. */
    ID_FRONT("id_front"),

    /** Reverse of the primary document, when it has one. */
    ID_BACK("id_back"),

    /** Front of the second document, when the workflow asks for one. */
    SECONDARY_ID_FRONT("secondary_id_front"),

    /** Reverse of the second document. */
    SECONDARY_ID_BACK("secondary_id_back"),

    /** Front of the third document, when the workflow asks for one. */
    TERTIARY_ID_FRONT("tertiary_id_front"),

    /** Reverse of the third document. */
    TERTIARY_ID_BACK("tertiary_id_back"),

    /** The selfie. */
    SELFIE_FRONT("selfie_front"),
}

/**
 * An ID-verification step submission.
 *
 * Document values are the workflow catalogue's own strings — the same vocabulary
 * `validIdTypes` is expressed in — not [DocumentType] wire values.
 *
 * [uploads] carries the opaque keys a session upload handed back, echoed exactly
 * as they were given. They are never taken apart or rebuilt: their shape is the
 * server's business, and a key assembled on the device would be a guess.
 *
 * [captureClassification] and [extraFrameUploads] are the document classifier's
 * fields: what it confirmed for each tier's front, and the extra frames of those
 * fronts, kept apart from [uploads]. Each is sent only when it is non-empty. Set
 * them with [withClassifierFields], which drops whatever belongs to a front that
 * is not being submitted.
 *
 * Not part of the supported surface; hidden for parity with iOS 1.3.0.
 */
@InternalDeepIDVApi
data class IdVerificationSubmission(
    val documentType: String,
    val secondaryDocumentType: String? = null,
    val tertiaryDocumentType: String? = null,
    val uploads: Map<SessionUploadSlot, String>,
    val captureClassification: CaptureClassificationPayload? = null,
    val extraFrameUploads: Map<ExtraFrameSlot, String> = emptyMap(),
) {
    /**
     * This submission with the classifier's fields: the classification of the
     * fronts being submitted, and the extra frames of those fronts.
     */
    fun withClassifierFields(
        classification: CaptureClassificationPayload?,
        extraFrames: Map<ExtraFrameSlot, String>,
    ): IdVerificationSubmission = copy(
        captureClassification = classification?.sent(uploads),
        extraFrameUploads = extraFrames.filterKeys { it.tier.frontSlot in uploads },
    )

    /** Whether any classifier field would be sent. */
    val hasClassifierFields: Boolean
        get() = captureClassification?.isEmpty == false || extraFrameUploads.isNotEmpty()

    /** This submission without the classifier's fields, as an older server accepts it. */
    val withoutClassifierFields: IdVerificationSubmission
        get() = copy(captureClassification = null, extraFrameUploads = emptyMap())
}
