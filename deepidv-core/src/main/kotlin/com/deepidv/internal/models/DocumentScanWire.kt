package com.deepidv.internal.models

import com.deepidv.DocumentScanResult
import kotlinx.serialization.Serializable

/**
 * The document scan response exactly as it comes off the wire.
 *
 * Split from the public result so `kotlinx.serialization` stays an
 * implementation detail: hosts get a plain data class they can construct in a
 * test, and adding a field to the contract does not change a public constructor.
 *
 * `address` and `mrzData` default to `null` because they are the only two
 * optional fields; the rest are contract-required, and a response missing one is
 * a mismatch worth surfacing rather than papering over.
 */
@Serializable
internal data class DocumentScanWire(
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
    val mrzData: String? = null,
    val rawFields: Map<String, String>,
    val confidence: Double,
)

/**
 * Folds the SDK-owned image keys into the decoded body.
 *
 * The endpoint has no idea which objects the SDK uploaded, so the keys are
 * carried here rather than read out of the response.
 */
internal fun DocumentScanWire.toResult(
    frontKey: String,
    backKey: String?,
): DocumentScanResult = DocumentScanResult(
    documentType = documentType,
    fullName = fullName,
    firstName = firstName,
    lastName = lastName,
    dateOfBirth = dateOfBirth,
    gender = gender,
    nationality = nationality,
    documentNumber = documentNumber,
    expirationDate = expirationDate,
    issuingCountry = issuingCountry,
    address = address,
    mrzData = mrzData,
    rawFields = rawFields,
    confidence = confidence,
    frontImageKey = frontKey,
    backImageKey = backKey,
)
