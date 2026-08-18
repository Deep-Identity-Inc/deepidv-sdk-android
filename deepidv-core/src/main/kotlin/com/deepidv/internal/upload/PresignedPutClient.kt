package com.deepidv.internal.upload

import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpRequest
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.toRawResponse
import com.deepidv.internal.retry.Retry
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Uploads bytes to a presigned S3 URL.
 *
 * Goes straight to the transport rather than through the API client, because two
 * things must be true of an S3 PUT that are not true of an API call: nothing
 * SDK-managed may be attached — no `x-api-key`, no `Accept`, since the signature
 * covers the headers and the key has no business at S3 — and the far longer
 * upload timeout applies instead of the API one.
 */
internal class PresignedPutClient(
    private val config: DeepIDVConfig,
    private val transport: HttpTransport,
    private val sleeper: suspend (Duration) -> Unit,
    private val jitter: () -> Double,
) {

    /** PUTs [bytes] to [url], retrying only what S3 says is worth retrying. */
    suspend fun put(url: String, bytes: ByteArray, contentType: String) {
        Retry.withRetry(
            maxRetries = config.maxRetries,
            initialDelay = config.initialRetryDelay,
            sleeper = sleeper,
            jitter = jitter,
        ) {
            attemptPut(url, bytes, contentType)
        }
    }

    private suspend fun attemptPut(url: String, bytes: ByteArray, contentType: String) {
        val request = HttpRequest(
            method = HttpMethod.PUT,
            url = url,
            headers = mapOf("Content-Type" to contentType),
            body = bytes,
        )

        val response = try {
            withTimeout(config.uploadTimeout) { transport.send(request) }
        } catch (e: TimeoutCancellationException) {
            throw DeepIDVException.timeout("Upload timed out after ${config.uploadTimeout}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepIDVException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.network(
                "S3 upload network error: ${e.message ?: e::class.java.simpleName}",
                cause = e,
            )
        }

        val status = response.status
        if (status in 200..299) return

        // The S3 response is attached in full: its XML body names the exact
        // signature or header mismatch, which is what a support thread needs.
        val raw = response.toRawResponse()

        // A 403 here means the signature has expired or never matched. Replaying
        // it produces the same 403, so it is terminal — the caller has to presign
        // again.
        if (status == 403) {
            throw DeepIDVException.api(
                "Presigned URL has expired or is invalid.",
                status = 403,
                code = "upload_url_expired",
                rawResponse = raw,
            )
        }
        throw DeepIDVException.api(
            "S3 upload failed: HTTP $status",
            status = status,
            code = "upload_error",
            rawResponse = raw,
        )
    }
}
