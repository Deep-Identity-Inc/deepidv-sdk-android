package com.deepidv.internal.upload

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.SessionUploadSlot
import com.deepidv.classifier.ExtraFrameSlot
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
 * matches by slot (by its `upload_type`), because a session upload is a set of
 * named places rather than a list — and because the server files the object under
 * the slot it was claimed for. Taking a map is what makes two images competing for
 * one slot impossible to express in the first place.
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
    ): Map<SessionUploadSlot, String> = uploadSlots(sessionId, files) { it.wireValue }

    /**
     * Uploads the extra frames of the document fronts, each under its own upload
     * type, the same way [upload] does. Their keys go in a submission's
     * `extra_frame_uploads`, never in its `uploads`.
     */
    suspend fun uploadExtraFrames(
        sessionId: String,
        files: Map<ExtraFrameSlot, FileInput>,
    ): Map<ExtraFrameSlot, String> = uploadSlots(sessionId, files) { it.wireValue }

    private suspend fun <Slot> uploadSlots(
        sessionId: String,
        files: Map<Slot, FileInput>,
        uploadType: (Slot) -> String,
    ): Map<Slot, String> {
        if (sessionId.isBlank()) {
            throw DeepIDVException.validation("sessionId must not be blank.")
        }
        if (files.isEmpty()) {
            throw DeepIDVException.validation("At least one file is required.")
        }

        val prepared = files.entries.associate { (slot, input) ->
            val bytes = input.normalize()
            val upload = PreparedUpload(
                slot = slot,
                uploadType = uploadType(slot),
                bytes = bytes,
                contentType = detectContentType(bytes),
            )
            upload.uploadType to upload
        }

        val presign: SessionPresignResponse = api.post(
            path = "/v1/sessions/${Auth.encodePathSegment(sessionId)}/uploads",
            body = SessionPresignRequest(
                files = prepared.values.map { upload ->
                    SessionPresignRequest.File(
                        fileName = upload.fileName,
                        contentType = upload.contentType,
                        uploadType = upload.uploadType,
                    )
                },
            ),
        )

        val signed = matchToRequested(presign, prepared.keys)

        coroutineScope {
            signed.map { (type, url) ->
                val upload = prepared.getValue(type)
                async { putClient.put(url.uploadUrl, upload.bytes, upload.contentType) }
            }.awaitAll()
        }

        return signed.entries.associate { (type, url) -> prepared.getValue(type).slot to url.fileKey }
    }

    /**
     * Pairs every signed URL back to the upload type it was asked for.
     *
     * Checked in both directions: a URL for a type nobody requested has nowhere
     * to go, and a requested type with no URL would silently drop an image the
     * caller believes was uploaded.
     */
    private fun matchToRequested(
        response: SessionPresignResponse,
        requested: Set<String>,
    ): Map<String, SessionPresignResponse.SignedUrl> {
        val matched = LinkedHashMap<String, SessionPresignResponse.SignedUrl>()
        response.signedUrls.forEach { url ->
            if (url.uploadType !in requested) {
                throw DeepIDVException.api(
                    "Presign returned upload_type '${url.uploadType}' not in the request.",
                )
            }
            matched[url.uploadType] = url
        }

        val missing = requested - matched.keys
        if (missing.isNotEmpty()) {
            throw DeepIDVException.api(
                "Presign returned no URL for ${missing.joinToString()}.",
            )
        }
        return matched
    }

    /**
     * A resolved file, ready to be signed for and PUT.
     *
     * The server keys the stored object on the upload type and the extension, so
     * the name only has to carry an extension that matches the detected bytes.
     */
    private class PreparedUpload<Slot>(
        val slot: Slot,
        val uploadType: String,
        val bytes: ByteArray,
        val contentType: String,
    ) {
        val fileName: String
            get() = "$uploadType.${if (contentType == "image/png") "png" else "jpg"}"
    }
}
