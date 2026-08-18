package com.deepidv.internal.services

import com.deepidv.DeepIDVException
import com.deepidv.DocumentScanResult
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.models.DocumentScanRequest
import com.deepidv.internal.models.DocumentScanWire
import com.deepidv.internal.models.toResult
import com.deepidv.internal.upload.FileUploader

/** Uploads a document's image(s) and reads the front through server-side OCR. */
internal class DocumentScanService(
    private val api: ApiClient,
    private val uploader: FileUploader,
) {

    /**
     * Scans [front], optionally uploading [back] alongside it.
     *
     * Both images go through the presigned upload so both come back with a file
     * key, but only the front is scanned — the endpoint reads one image. The
     * back's key is returned on the result so a caller that needs it later does
     * not have to upload the same bytes twice.
     *
     * The uploader resolves every input to bytes before it opens a socket, so a
     * bad file fails as a validation error with nothing sent.
     */
    suspend fun scan(
        front: FileInput,
        back: FileInput? = null,
        type: DocumentType = DocumentType.AUTO,
    ): DocumentScanResult {
        val inputs = listOfNotNull(front, back)
        val keys = uploader.upload(inputs)

        // The uploader already guarantees one key per input; checked again here
        // so a future change there cannot turn into a key read off the wrong
        // index further down.
        if (keys.size != inputs.size) {
            throw DeepIDVException.api(
                "Upload returned ${keys.size} keys for ${inputs.size} image(s).",
                status = null,
            )
        }

        val frontKey = keys[0]
        val backKey = if (back != null) keys[1] else null

        val wire: DocumentScanWire = api.post(
            path = SCAN_PATH,
            body = DocumentScanRequest(image = frontKey, documentType = type.wireValue),
        )
        return wire.toResult(frontKey = frontKey, backKey = backKey)
    }

    private companion object {
        const val SCAN_PATH = "/v1/document/scan"
    }
}
