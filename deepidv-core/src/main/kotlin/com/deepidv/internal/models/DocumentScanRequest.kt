package com.deepidv.internal.models

import kotlinx.serialization.Serializable

/**
 * Body of the document scan call.
 *
 * [image] is an S3 file key from the presigned upload, never inline image data —
 * the endpoint reads the object itself. Only the front is ever scanned; a back
 * image is uploaded so its key exists, but the endpoint takes a single image.
 */
@Serializable
internal data class DocumentScanRequest(
    val image: String,
    val documentType: String,
)
