package com.deepidv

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
enum class SessionUploadSlot(internal val wireValue: String) {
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
    SELFIE_FRONT("selfie_front");

    companion object {
        /** The slot [value] names, or `null` when it names none of them. */
        internal fun fromWire(value: String): SessionUploadSlot? =
            entries.firstOrNull { it.wireValue == value }
    }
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
 * Not part of the supported surface; hidden for parity with iOS 1.3.0.
 */
@InternalDeepIDVApi
data class IdVerificationSubmission(
    val documentType: String,
    val secondaryDocumentType: String? = null,
    val tertiaryDocumentType: String? = null,
    val uploads: Map<SessionUploadSlot, String>,
)
