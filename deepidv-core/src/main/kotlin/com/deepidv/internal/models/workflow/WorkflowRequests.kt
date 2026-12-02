package com.deepidv.internal.models.workflow

import com.deepidv.IdVerificationSubmission
import com.deepidv.WorkflowUser
import com.deepidv.internal.models.classifier.toJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The create-session body.
 *
 * The user is flattened into the request rather than nested, which is the shape
 * the endpoint expects. Optional fields are omitted entirely when absent rather
 * than sent as `null`.
 */
@Serializable
internal data class CreateSessionRequest(
    val email: String,
    @SerialName("first_name") val firstName: String,
    @SerialName("last_name") val lastName: String,
    val phone: String? = null,
    @SerialName("external_id") val externalId: String? = null,
    @SerialName("expires_in_hours") val expiresInHours: Int? = null,
)

/**
 * The ID-verification step body.
 *
 * [uploads] goes out keyed by slot name, and its values are the keys a session
 * upload handed back — echoed verbatim, never reconstructed. The classifier's
 * [captureClassification] and [extraFrameUploads] are omitted unless set.
 */
@Serializable
internal data class IdVerificationSubmissionWire(
    @SerialName("document_type") val documentType: String,
    @SerialName("secondary_document_type") val secondaryDocumentType: String? = null,
    @SerialName("tertiary_document_type") val tertiaryDocumentType: String? = null,
    val uploads: Map<String, String>,
    @SerialName("capture_classification") val captureClassification: JsonObject? = null,
    @SerialName("extra_frame_uploads") val extraFrameUploads: Map<String, String>? = null,
)

internal fun WorkflowUser.toCreateRequest(expiresInHours: Int?): CreateSessionRequest =
    CreateSessionRequest(
        email = email,
        firstName = firstName,
        lastName = lastName,
        phone = phone,
        externalId = externalId,
        expiresInHours = expiresInHours,
    )

internal fun IdVerificationSubmission.toWire(): IdVerificationSubmissionWire =
    IdVerificationSubmissionWire(
        documentType = documentType,
        secondaryDocumentType = secondaryDocumentType,
        tertiaryDocumentType = tertiaryDocumentType,
        uploads = uploads.entries.associate { (slot, key) -> slot.wireValue to key },
        captureClassification = captureClassification?.takeUnless { it.isEmpty }?.toJson(),
        extraFrameUploads = extraFrameUploads
            .takeIf { it.isNotEmpty() }
            ?.entries
            ?.associate { (slot, key) -> slot.wireValue to key },
    )
