package com.deepidv.internal.http

/**
 * A transport that answers from a script instead of a socket.
 *
 * Records every request it is handed, so a test can assert on what actually went
 * on the wire, and replays queued outcomes in order so multi-attempt behaviour
 * (retry, then succeed) is expressible as data.
 */
internal class HttpTransportStub : HttpTransport {

    /** Every request sent, in order. */
    val requests = mutableListOf<HttpRequest>()

    private val scripted = ArrayDeque<Result<HttpResponse>>()

    /** Answer once the script runs dry. Defaults to an empty JSON object. */
    var fallback: (HttpRequest) -> HttpResponse = { json(200, "{}") }

    /** Number of requests received so far. */
    val callCount: Int get() = requests.size

    /** The single request sent, failing the read if there was not exactly one. */
    val onlyRequest: HttpRequest
        get() = requests.singleOrNull()
            ?: error("Expected exactly one request, got ${requests.size}")

    fun enqueue(response: HttpResponse): HttpTransportStub = apply {
        scripted.addLast(Result.success(response))
    }

    fun enqueue(status: Int, body: String, headers: Map<String, String> = emptyMap()) =
        enqueue(json(status, body, headers))

    fun enqueueFailure(error: Throwable): HttpTransportStub = apply {
        scripted.addLast(Result.failure(error))
    }

    override suspend fun send(request: HttpRequest): HttpResponse {
        requests += request
        val next = scripted.removeFirstOrNull() ?: return fallback(request)
        return next.getOrThrow()
    }

    private companion object {
        fun json(
            status: Int,
            body: String,
            headers: Map<String, String> = emptyMap(),
        ): HttpResponse = HttpResponse(
            status = status,
            headers = headers.mapKeys { (key, _) -> key.lowercase() },
            body = body.encodeToByteArray().takeIf { it.isNotEmpty() },
        )
    }
}
