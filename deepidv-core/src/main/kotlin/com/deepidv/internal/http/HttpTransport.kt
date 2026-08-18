package com.deepidv.internal.http

import com.deepidv.RawResponse

/** The HTTP verbs the SDK sends. */
internal enum class HttpMethod { GET, POST, PUT, PATCH, DELETE }

/** A fully-resolved request: absolute URL, final headers, encoded body. */
internal data class HttpRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray?,
)

/** A response with header keys lowercased and an empty body normalized to `null`. */
internal data class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray?,
)

/**
 * The seam every network call goes through.
 *
 * Deliberately narrow — bytes in, bytes out, no OkHttp types — so tests can
 * script whole conversations without a socket, and so the OkHttp dependency
 * stops at the one implementation below it.
 */
internal fun interface HttpTransport {
    suspend fun send(request: HttpRequest): HttpResponse
}

/** Captures a response for attachment to an error, lowercasing header keys. */
internal fun HttpResponse.toRawResponse(): RawResponse = RawResponse(
    status = status,
    headers = headers.mapKeys { (key, _) -> key.lowercase() },
    body = body?.takeIf { it.isNotEmpty() },
)
