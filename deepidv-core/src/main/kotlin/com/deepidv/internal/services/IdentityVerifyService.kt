package com.deepidv.internal.services

import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.IdentityVerifyResult
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.models.IdentityVerifyRequest
import com.deepidv.internal.models.IdentityVerifyWire
import com.deepidv.internal.models.toResult
import com.deepidv.internal.upload.FileUploader

/** Uploads a document and a selfie, then asks the API whether they agree. */
internal class IdentityVerifyService(
    private val api: ApiClient,
    private val uploader: FileUploader,
) {

    /**
     * Verifies [selfie] against [documentFront], optionally uploading
     * [documentBack] alongside them.
     *
     * The selfie is uploaded last so its key is always the final one, whether or
     * not a back image sits in the middle. Only the front and the selfie reach
     * the endpoint; the back's key is returned but never sent.
     */
    suspend fun verify(
        documentFront: FileInput,
        documentBack: FileInput? = null,
        selfie: FileInput,
        type: DocumentType = DocumentType.AUTO,
    ): IdentityVerifyResult {
        val inputs = listOfNotNull(documentFront, documentBack) + selfie
        val keys = uploader.upload(inputs)

        // See the document scan service: the uploader already promises this, and
        // the guard is what keeps a broken promise from becoming a mismatched
        // key rather than an error.
        if (keys.size != inputs.size) {
            throw DeepIDVException.api(
                "Upload returned ${keys.size} keys for ${inputs.size} image(s).",
                status = null,
            )
        }

        val frontKey = keys[0]
        val backKey = if (documentBack != null) keys[1] else null
        val selfieKey = keys.last()

        val wire: IdentityVerifyWire = api.post(
            path = VERIFY_PATH,
            body = IdentityVerifyRequest(
                documentImage = frontKey,
                faceImage = selfieKey,
                documentType = type.wireValue,
            ),
        )
        return wire.toResult(frontKey = frontKey, backKey = backKey, selfieKey = selfieKey)
    }

    private companion object {
        const val VERIFY_PATH = "/v1/identity/verify"
    }
}
