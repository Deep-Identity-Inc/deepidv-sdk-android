package com.deepidv.internal.models

import kotlinx.serialization.Serializable

/**
 * Body of the identity verify call.
 *
 * Two file keys: the document front and the selfie. A document back may have
 * been uploaded alongside them, but it has no slot here and is never sent.
 */
@Serializable
internal data class IdentityVerifyRequest(
    val documentImage: String,
    val faceImage: String,
    val documentType: String,
)
