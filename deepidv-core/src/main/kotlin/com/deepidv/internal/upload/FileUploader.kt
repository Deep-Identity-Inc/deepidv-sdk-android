package com.deepidv.internal.upload

import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransport
import com.deepidv.normalize
import com.deepidv.requirePresignable
import kotlin.random.Random
import kotlin.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The presigned upload path every feature module shares. */
internal class FileUploader(
    private val config: DeepIDVConfig,
    private val apiClient: ApiClient,
    transport: HttpTransport,
    sleeper: suspend (Duration) -> Unit = { delay(it) },
    jitter: () -> Double = { Random.Default.nextDouble() },
) {

    private val putClient = PresignedPutClient(config, transport, sleeper, jitter)

    /**
     * Uploads [inputs] and returns their file keys in input order.
     *
     * Every input is resolved and type-checked first, so a bad file fails before
     * a single request is sent rather than after the batch is half uploaded.
     * Then one presign call covers the whole batch, and the PUTs run in parallel
     * — the first failure cancels its siblings instead of leaving orphaned
     * uploads racing to finish.
     *
     * @param contentType overrides magic-byte detection for every file in the batch.
     */
    suspend fun upload(inputs: List<FileInput>, contentType: String? = null): List<String> {
        if (inputs.isEmpty()) {
            throw DeepIDVException.validation("At least one file is required.")
        }

        val files = inputs.map { input ->
            val bytes = input.normalize().requirePresignable()
            PreparedFile(bytes = bytes, contentType = contentType ?: detectContentType(bytes))
        }

        val presign: PresignResponse = apiClient.post(
            path = PRESIGN_PATH,
            body = PresignRequest(
                files = files.map { PresignRequest.File(it.contentType, it.bytes.size) },
            ),
        )

        // Both directions are a bug: more uploads than files leaves a signed URL
        // unaccounted for, fewer silently drops a file the caller believes was
        // uploaded.
        if (presign.uploads.size != files.size) {
            throw DeepIDVException.api(
                "Presign returned ${presign.uploads.size} uploads for ${files.size} files",
                status = null,
            )
        }
        presign.uploads.forEach { upload ->
            if (upload.uploadUrl.toHttpUrlOrNull() == null) {
                throw DeepIDVException.api("Presign returned an invalid upload URL.", status = null)
            }
        }

        coroutineScope {
            presign.uploads.mapIndexed { index, upload ->
                val file = files[index]
                async { putClient.put(upload.uploadUrl, file.bytes, file.contentType) }
            }.awaitAll()
        }

        return presign.uploads.map { it.fileKey }
    }

    private class PreparedFile(val bytes: ByteArray, val contentType: String)

    private companion object {
        const val PRESIGN_PATH = "/v1/upload/presign"
    }
}
