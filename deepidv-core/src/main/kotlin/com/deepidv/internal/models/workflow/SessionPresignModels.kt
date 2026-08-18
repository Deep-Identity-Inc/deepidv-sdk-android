package com.deepidv.internal.models.workflow

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The session presign body — one entry per file, each claiming a named slot.
 *
 * Snake case here, unlike the standalone presign endpoint's camel: a different
 * endpoint with a different contract, not an inconsistency to paper over.
 */
@Serializable
internal data class SessionPresignRequest(val files: List<File>) {

    @Serializable
    internal data class File(
        @SerialName("file_name") val fileName: String,
        @SerialName("content_type") val contentType: String,
        @SerialName("upload_type") val uploadType: String,
    )
}

/**
 * The signed URLs, each tagged with the slot it belongs to.
 *
 * Tagged rather than index-aligned, so the response is matched back to the
 * request by slot and a reordering server cannot silently swap two images.
 */
@Serializable
internal data class SessionPresignResponse(
    @SerialName("signed_urls") val signedUrls: List<SignedUrl> = emptyList(),
) {

    @Serializable
    internal data class SignedUrl(
        @SerialName("file_key") val fileKey: String,
        @SerialName("upload_type") val uploadType: String,
        @SerialName("upload_url") val uploadUrl: String,
    )
}
