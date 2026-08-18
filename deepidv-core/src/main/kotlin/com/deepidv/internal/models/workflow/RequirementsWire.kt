package com.deepidv.internal.models.workflow

import com.deepidv.StepRequirements
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The ID-verification step's configuration.
 *
 * `document` and `face` are required, while everything inside them defaults:
 * a known step type arriving without its two halves is a contract break, but an
 * individual flag the backend has not started sending yet is not.
 */
@Serializable
internal data class IdVerificationRequirementsWire(
    val document: Document,
    val face: Face,
) {

    @Serializable
    internal data class Document(
        @SerialName("require_front_only") val requireFrontOnly: Boolean = false,
        @SerialName("front_only_document_types") val frontOnlyDocumentTypes: List<String> = emptyList(),
        @SerialName("require_secondary_id") val requireSecondaryId: Boolean = false,
        @SerialName("require_tertiary_id") val requireTertiaryId: Boolean = false,
        @SerialName("valid_id_types") val validIdTypes: List<String> = emptyList(),
        @SerialName("valid_states") val validStates: List<String> = emptyList(),
    )

    @Serializable
    internal data class Face(
        @SerialName("face_front_photo_only") val faceFrontPhotoOnly: Boolean = false,
    )
}

/** The liveness step's configuration. Both fields are enforced server-side. */
@Serializable
internal data class FaceLivenessRequirementsWire(
    @SerialName("challenge_type") val challengeType: String,
    @SerialName("confidence_threshold") val confidenceThreshold: Int,
)

internal fun IdVerificationRequirementsWire.toRequirements(): StepRequirements.IdVerification =
    StepRequirements.IdVerification(
        document = StepRequirements.IdVerification.Document(
            requireFrontOnly = document.requireFrontOnly,
            frontOnlyDocumentTypes = document.frontOnlyDocumentTypes,
            requireSecondaryId = document.requireSecondaryId,
            requireTertiaryId = document.requireTertiaryId,
            validIdTypes = document.validIdTypes,
            validStates = document.validStates,
        ),
        face = StepRequirements.IdVerification.Face(
            faceFrontPhotoOnly = face.faceFrontPhotoOnly,
        ),
    )

internal fun FaceLivenessRequirementsWire.toRequirements(): StepRequirements.FaceLiveness =
    StepRequirements.FaceLiveness(
        challengeType = challengeType,
        confidenceThreshold = confidenceThreshold,
    )
