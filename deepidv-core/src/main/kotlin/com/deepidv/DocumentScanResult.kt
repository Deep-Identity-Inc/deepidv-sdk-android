package com.deepidv

/**
 * The OCR reading of an identity document.
 *
 * Every text field is non-null: the endpoint returns the full set on success and
 * fills unreadable entries with an empty string rather than omitting them, so a
 * caller can render a form without a null check per field. Only [address] and
 * [mrzData] are genuinely optional — plenty of documents carry neither.
 *
 * The image keys are added by the SDK, not the endpoint. They are the S3 keys of
 * the images that were uploaded for this scan, and can be handed to later calls
 * that take a document image without re-uploading it.
 */
data class DocumentScanResult(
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
    /** Raw machine-readable-zone text, when the document has an MRZ. */
    val mrzData: String?,
    /** Every field the OCR read, including ones without a typed slot above. */
    val rawFields: Map<String, String>,
    /** OCR confidence on a **0–1** scale. */
    val confidence: Double,
    /** S3 key of the uploaded front image. */
    val frontImageKey: String,
    /** S3 key of the uploaded back image, or `null` when only a front was sent. */
    val backImageKey: String?,
)
