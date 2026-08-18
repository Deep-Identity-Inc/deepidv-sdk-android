package com.deepidv

/**
 * The combined verdict of a document read, a face detection and a face match.
 *
 * [verified] is the server's overall call. The three nested blocks are there so
 * a caller that wants to apply its own policy — a stricter match threshold, say —
 * has the evidence to do it with.
 *
 * Note the scale: everything here is **0–100**, unlike [DocumentScanResult],
 * whose confidence is 0–1. The SDK reports each endpoint's numbers exactly as
 * they arrive rather than normalising them to a common range, so a value can
 * always be traced back to a response body.
 */
data class IdentityVerifyResult(
    /** The server's overall pass/fail. */
    val verified: Boolean,
    /** What the OCR read off the document. */
    val document: Document,
    /** Whether a face was found in the selfie. */
    val faceDetection: FaceDetection,
    /** How well the selfie matched the document portrait. */
    val faceMatch: FaceMatch,
    /** Overall confidence on a **0–100** scale. */
    val overallConfidence: Double,
    /** S3 key of the uploaded document front image. */
    val documentFrontKey: String,
    /** S3 key of the uploaded document back image, or `null` when none was sent. */
    val documentBackKey: String?,
    /** S3 key of the uploaded selfie. */
    val selfieKey: String,
) {

    /**
     * The document fields this endpoint returns.
     *
     * A deliberately smaller set than [DocumentScanResult]: verification reports
     * no MRZ text and no raw field map, so those are absent here rather than
     * present and always empty.
     */
    data class Document(
        /** The document class the server settled on, e.g. `"passport"`. */
        val documentType: String,
        /** Full name as printed. */
        val fullName: String,
        /** Given name(s). */
        val firstName: String,
        /** Family name. */
        val lastName: String,
        /** Date of birth as printed on the document. */
        val dateOfBirth: String,
        /** Gender as printed on the document. */
        val gender: String,
        /** Nationality as printed on the document. */
        val nationality: String,
        /** The document's own number. */
        val documentNumber: String,
        /** Expiry date as printed on the document. */
        val expirationDate: String,
        /** Issuing country. */
        val issuingCountry: String,
        /** Address, when the document prints one. */
        val address: String?,
        /** OCR confidence on a **0–100** scale. */
        val confidence: Double,
    )

    /** Whether the selfie contained a usable face. */
    data class FaceDetection(
        /** True when a face was found. */
        val faceDetected: Boolean,
        /** Detection confidence on a **0–100** scale. */
        val confidence: Double,
    )

    /** How the selfie compared against the portrait on the document. */
    data class FaceMatch(
        /** True when [confidence] cleared [threshold]. */
        val isMatch: Boolean,
        /** Match confidence on a **0–100** scale. */
        val confidence: Double,
        /** The bar [confidence] had to clear, on a **0–100** scale. */
        val threshold: Double,
    )
}
