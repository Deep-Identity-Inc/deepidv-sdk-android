package com.deepidv.internal.http

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * The default transport.
 *
 * Bridges `Call.enqueue` — OkHttp's own async path, already off the main thread —
 * into a suspending call, so there is no dispatcher hop to reason about and no
 * injectable dispatcher to get wrong. Coroutine cancellation cancels the
 * in-flight call rather than leaking a socket until it completes.
 *
 * OkHttp's own call, read and write timeouts are left at their defaults on
 * purpose: the SDK's per-attempt timeout is enforced a layer up, and letting
 * OkHttp also arm one would mean two competing deadlines with the shorter one
 * silently winning.
 */
internal class OkHttpTransport(
    private val client: OkHttpClient = OkHttpClient(),
) : HttpTransport {

    override suspend fun send(request: HttpRequest): HttpResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request.toOkHttpRequest())
            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { it.toHttpResponse() }
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                        return
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }
}

private fun HttpRequest.toOkHttpRequest(): Request {
    val builder = Request.Builder().url(url)
    headers.forEach { (name, value) -> builder.header(name, value) }

    // GET and DELETE never carry a payload; everything else sends the encoded
    // body under whatever Content-Type the caller resolved.
    val requestBody = when (method) {
        HttpMethod.GET, HttpMethod.DELETE -> null
        else -> {
            val mediaType = headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value
                ?.toMediaTypeOrNull()
            (body ?: ByteArray(0)).toRequestBody(mediaType)
        }
    }
    return builder.method(method.name, requestBody).build()
}

private fun Response.toHttpResponse(): HttpResponse = HttpResponse(
    status = code,
    headers = buildMap {
        headers.forEach { (name, value) -> put(name.lowercase(), value) }
    },
    body = body.bytes().takeIf { it.isNotEmpty() },
)
