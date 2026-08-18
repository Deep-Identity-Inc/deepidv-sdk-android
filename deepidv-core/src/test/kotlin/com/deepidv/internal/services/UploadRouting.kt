package com.deepidv.internal.services

import com.deepidv.DeepIDVConfig
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpRequest
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.upload.FileUploader
import kotlin.time.Duration
import kotlinx.coroutines.delay

/**
 * The scripting a service test needs: a presign that echoes back one key per
 * file, an S3 that accepts anything, and one endpoint whose answer the test
 * chooses.
 *
 * Routed by URL rather than queued in order, because the PUTs run in parallel and
 * a positional script would depend on which one happened to finish first.
 */
internal const val PRESIGN_PATH = "/v1/upload/presign"
internal const val UPLOAD_HOST = "https://s3.example.com"

internal val TEST_API_KEY = "sk_live_super_secret_1234"

/** Four bytes that pass magic-byte detection as a JPEG. */
internal val jpegBytes: ByteArray
    get() = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

internal fun testConfig(maxRetries: Int = 0): DeepIDVConfig =
    DeepIDVConfig(apiKey = TEST_API_KEY, maxRetries = maxRetries)

internal fun uploadRoutingStub(
    endpointStatus: Int = 200,
    endpointBody: String = "{}",
    endpointHeaders: Map<String, String> = emptyMap(),
): HttpTransportStub = HttpTransportStub().apply {
    fallback = { request ->
        when {
            request.url.endsWith(PRESIGN_PATH) -> HttpResponse(
                status = 200,
                headers = emptyMap(),
                body = presignBody(request.fileCount()).encodeToByteArray(),
            )

            request.url.startsWith(UPLOAD_HOST) -> HttpResponse(200, emptyMap(), null)

            else -> HttpResponse(
                status = endpointStatus,
                headers = endpointHeaders.mapKeys { (key, _) -> key.lowercase() },
                body = endpointBody.encodeToByteArray().takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** One upload entry per requested file, keyed by position so order is assertable. */
private fun presignBody(count: Int): String {
    val uploads = (0 until count).joinToString(",") { index ->
        """{"uploadUrl":"$UPLOAD_HOST/$index","fileKey":"key-$index"}"""
    }
    return """{"uploads":[$uploads]}"""
}

/** How many files the presign body asked for. */
private fun HttpRequest.fileCount(): Int =
    body?.decodeToString()?.split("\"contentType\"")?.size?.minus(1) ?: 0

internal val HttpTransportStub.uploadRequests: List<HttpRequest>
    get() = requests.filter { it.url.startsWith(UPLOAD_HOST) }

internal fun HttpTransportStub.endpointBodyFor(path: String): String =
    requests.single { it.url.endsWith(path) }.body!!.decodeToString()

internal fun HttpTransportStub.documentScanService(config: DeepIDVConfig = testConfig()) =
    documentScanServiceOn(this, config)

internal fun HttpTransportStub.identityVerifyService(config: DeepIDVConfig = testConfig()) =
    identityVerifyServiceOn(this, config)

internal fun documentScanServiceOn(
    transport: HttpTransport,
    config: DeepIDVConfig = testConfig(),
) = DocumentScanService(
    api = ApiClient(config = config, transport = transport),
    uploader = uploader(transport, config),
)

internal fun identityVerifyServiceOn(
    transport: HttpTransport,
    config: DeepIDVConfig = testConfig(),
) = IdentityVerifyService(
    api = ApiClient(config = config, transport = transport),
    uploader = uploader(transport, config),
)

private fun uploader(transport: HttpTransport, config: DeepIDVConfig) = FileUploader(
    config = config,
    apiClient = ApiClient(config = config, transport = transport),
    transport = transport,
)

/**
 * Answers everything from [stub] except calls to [path], which never come back.
 *
 * Under a virtual scheduler the request timeout is what eventually fires, which
 * is the only way to reach the timeout branch without a real socket.
 */
internal fun timingOutTransport(path: String, stub: HttpTransportStub): HttpTransport =
    HttpTransport { request ->
        if (request.url.endsWith(path)) {
            delay(Duration.INFINITE)
            error("unreachable")
        }
        stub.send(request)
    }
