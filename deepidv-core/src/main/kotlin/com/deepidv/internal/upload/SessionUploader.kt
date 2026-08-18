package com.deepidv.internal.upload

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.SessionUploadSlot
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.models.workflow.SessionPresignRequest
import com.deepidv.internal.models.workflow.SessionPresignResponse
import com.deepidv.normalize
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Uploads a workflow session's images, each into the named slot it belongs to.
 *
 * The standalone uploader matches files to signed URLs by position; this one
 * matches by slot, because a session upload is a set of named places rather than
 * a list — and because the server files the object under the slot it was claimed
 * for. Taking a map is what makes two images competing for one slot impossible to
 * express in the first place.
 */
internal class SessionUploader(
    private val api: ApiClient,
    private val putClient: PresignedPutClient,
) {

    /**
     * Uploads [files] and returns the opaque key the server filed each one under.
     *
     * Every input is resolved and type-checked first, so a bad file fails before
     * a single request is sent rather than after the batch is half uploaded. Then
     * one presign call covers the whole set, and the PUTs run in parallel — the
     * first failure cancels its siblings instead of leaving orphaned uploads
     * racing to finish.
     */
    suspend fun upload(
        sessionId: String,
        files: Map<SessionUploadSlot, FileInput>,
    ): Map<SessionUploadSlot, String> {
        if (sessionId.isBlank()) {
            throw DeepIDVException.validation("sessionId must not be blank.")
        }
        if (files.isEmpty()) {
            throw DeepIDVException.validation("At least one file is required.")
        }

        val prepared = files.mapValues { (slot, input) ->
            val bytes = input.normalize()
            val contentType = detectContentType(bytes)
            PreparedUpload(slot = slot, bytes = bytes, contentType = contentType)
        }

        val presign: SessionPresignResponse = api.post(
            path = "/v1/sessions/${Auth.encodePathSegment(sessionId)}/uploads",
            body = SessionPresignRequest(
                files = prepared.values.map { upload ->
                    SessionPresignRequest.File(
                        fileName = upload.fileName,
                        contentType = upload.contentType,
                        uploadType = upload.slot.wireValue,
                    )
                },
            ),
        )

        val signed = matchToSlots(presign, prepared.keys)

        coroutineScope {
            signed.map { (slot, url) ->
                val upload = prepared.getValue(slot)
                async { putClient.put(url.uploadUrl, upload.bytes, upload.contentType) }
            }.awaitAll()
        }

        return signed.mapValues { (_, url) -> url.fileKey }
    }

    /**
     * Pairs every signed URL back to the slot it was asked for.
     *
     * Checked in both directions: a URL for a slot nobody requested has nowhere
     * to go, and a requested slot with no URL would silently drop an image the
     * caller believes was uploaded.
     */
    private fun matchToSlots(
        response: SessionPresignResponse,
        requested: Set<SessionUploadSlot>,
    ): Map<SessionUploadSlot, SessionPresignResponse.SignedUrl> {
        val matched = LinkedHashMap<SessionUploadSlot, SessionPresignResponse.SignedUrl>()
        response.signedUrls.forEach { url ->
            val slot = SessionUploadSlot.fromWire(url.uploadType)
                ?: throw DeepIDVException.api(
                    "Presign returned an unknown upload slot '${url.uploadType}'.",
                )
            if (slot !in requested) {
                throw DeepIDVException.api(
                    "Presign returned a URL for '${url.uploadType}', which was not requested.",
                )
            }
            matched[slot] = url
        }

        val missing = requested - matched.keys
        if (missing.isNotEmpty()) {
            throw DeepIDVException.api(
                "Presign returned no URL for ${missing.joinToString { it.wireValue }}.",
            )
        }
        return matched
    }

    /**
     * A resolved file, ready to be signed for and PUT.
     *
     * The server keys the stored object on the slot and the extension, so the
     * name only has to carry an extension that matches the detected bytes.
     */
    private class PreparedUpload(
        val slot: SessionUploadSlot,
        val bytes: ByteArray,
        val contentType: String,
    ) {
        val fileName: String
            get() = "${slot.wireValue}.${if (contentType == "image/png") "png" else "jpg"}"
    }
}
