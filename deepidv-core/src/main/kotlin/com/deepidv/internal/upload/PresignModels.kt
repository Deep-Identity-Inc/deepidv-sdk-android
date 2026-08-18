package com.deepidv.internal.upload

import kotlinx.serialization.Serializable

/**
 * Body of the presign call — one entry per file in the batch.
 *
 * Both fields are signed into the resulting URL, so the PUT that follows must
 * send exactly [File.byteLength] bytes under exactly [File.contentType] or S3
 * rejects it with a 403. This wire shape is camelCase, unlike most of the API.
 */
@Serializable
internal data class PresignRequest(val files: List<File>) {
    @Serializable
    internal data class File(val contentType: String, val byteLength: Int)
}

/**
 * Presign response. Entries are index-aligned with the requested files: upload
 * *i* belongs to file *i*.
 */
@Serializable
internal data class PresignResponse(val uploads: List<Upload>) {
    @Serializable
    internal data class Upload(val uploadUrl: String, val fileKey: String)
}
