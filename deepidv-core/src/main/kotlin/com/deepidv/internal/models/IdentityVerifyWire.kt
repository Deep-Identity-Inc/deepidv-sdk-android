package com.deepidv.internal.models

import com.deepidv.IdentityVerifyResult
import kotlinx.serialization.Serializable

/**
 * The identity verify response exactly as it comes off the wire.
 *
 * The nesting mirrors the response body one level for one level, so a field that
 * moves between blocks in the contract is a compile error here rather than a
 * silently absent value.
 */
@Serializable
internal data class IdentityVerifyWire(
    val verified: Boolean,
    val document: Document,
    val faceDetection: FaceDetection,
    val faceMatch: FaceMatch,
    val overallConfidence: Double,
) {

    @Serializable
    internal data class Document(
        val documentType: String,
        val fullName: String,
        val firstName: String,
        val lastName: String,
        val dateOfBirth: String,
        val gender: String,
        val nationality: String,
        val documentNumber: String,
        val expirationDate: String,
        val issuingCountry: String,
        val address: String? = null,
        val confidence: Double,
    )

    @Serializable
    internal data class FaceDetection(
        val faceDetected: Boolean,
        val confidence: Double,
    )

    @Serializable
    internal data class FaceMatch(
        val isMatch: Boolean,
        val confidence: Double,
        val threshold: Double,
    )
}

/**
 * Folds the three SDK-owned image keys into the decoded body.
 *
 * The back key is included even though the endpoint never saw it: the caller
 * uploaded that image through the SDK and has a reasonable claim on its key.
 */
internal fun IdentityVerifyWire.toResult(
    frontKey: String,
    backKey: String?,
    selfieKey: String,
): IdentityVerifyResult = IdentityVerifyResult(
    verified = verified,
    document = IdentityVerifyResult.Document(
        documentType = document.documentType,
        fullName = document.fullName,
        firstName = document.firstName,
        lastName = document.lastName,
        dateOfBirth = document.dateOfBirth,
        gender = document.gender,
        nationality = document.nationality,
        documentNumber = document.documentNumber,
        expirationDate = document.expirationDate,
        issuingCountry = document.issuingCountry,
        address = document.address,
        confidence = document.confidence,
    ),
    faceDetection = IdentityVerifyResult.FaceDetection(
        faceDetected = faceDetection.faceDetected,
        confidence = faceDetection.confidence,
    ),
    faceMatch = IdentityVerifyResult.FaceMatch(
        isMatch = faceMatch.isMatch,
        confidence = faceMatch.confidence,
        threshold = faceMatch.threshold,
    ),
    overallConfidence = overallConfidence,
    documentFrontKey = frontKey,
    documentBackKey = backKey,
    selfieKey = selfieKey,
)
