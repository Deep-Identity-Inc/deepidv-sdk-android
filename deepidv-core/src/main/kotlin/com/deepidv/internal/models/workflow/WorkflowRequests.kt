package com.deepidv.internal.models.workflow

import com.deepidv.IdVerificationSubmission
import com.deepidv.WorkflowUser
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
 * upload handed back — echoed verbatim, never reconstructed.
 */
@Serializable
internal data class IdVerificationSubmissionWire(
    @SerialName("document_type") val documentType: String,
    @SerialName("secondary_document_type") val secondaryDocumentType: String? = null,
    @SerialName("tertiary_document_type") val tertiaryDocumentType: String? = null,
    val uploads: Map<String, String>,
)

/**
 * The liveness step body.
 *
 * One endpoint, two actions: `start` mints a session to stream against, and
 * `complete` asks for the verdict once the challenge is over.
 */
@Serializable
internal data class FaceLivenessActionBody(val action: String) {
    internal companion object {
        val START = FaceLivenessActionBody("start")
        val COMPLETE = FaceLivenessActionBody("complete")
    }
}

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
    )
