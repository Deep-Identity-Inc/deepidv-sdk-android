package com.deepidv.internal.http

import com.deepidv.ApiErrorCode
import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.RawResponse
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.retry.Retry
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The single point of contact with the deepidv API.
 *
 * Owns the whole request pipeline — URL joining, header precedence, body
 * encoding, the per-attempt timeout, retry, and the status-to-error mapping — so
 * no feature service has to re-derive any of it.
 *
 * [sleeper], [jitter] and [now] are constructor seams rather than globals: they
 * let a test assert the exact retry schedule and the exact `Retry-After`
 * arithmetic without touching the wall clock.
 */
internal class ApiClient(
    val config: DeepIDVConfig,
    val transport: HttpTransport,
    val sleeper: suspend (Duration) -> Unit = { delay(it) },
    val jitter: () -> Double = { Random.Default.nextDouble() },
    val now: () -> Instant = { Clock.System.now() },
) {

    suspend inline fun <reified T> get(
        path: String,
        options: RequestOptions = RequestOptions(),
    ): T = decode(send(HttpMethod.GET, path, null, options))

    suspend inline fun <reified B, reified T> post(
        path: String,
        body: B,
        options: RequestOptions = RequestOptions(),
    ): T = decode(send(HttpMethod.POST, path, encode(body), options))

    suspend inline fun <reified B, reified T> put(
        path: String,
        body: B,
        options: RequestOptions = RequestOptions(),
    ): T = decode(send(HttpMethod.PUT, path, encode(body), options))

    suspend inline fun <reified B, reified T> patch(
        path: String,
        body: B,
        options: RequestOptions = RequestOptions(),
    ): T = decode(send(HttpMethod.PATCH, path, encode(body), options))

    suspend inline fun <reified T> delete(
        path: String,
        options: RequestOptions = RequestOptions(),
    ): T = decode(send(HttpMethod.DELETE, path, null, options))

    /**
     * Builds the request once and replays it under the retry loop — every
     * attempt sends byte-identical bytes to the same URL.
     */
    suspend fun send(
        method: HttpMethod,
        path: String,
        body: ByteArray?,
        options: RequestOptions,
    ): HttpResponse {
        val request = HttpRequest(
            method = method,
            url = Auth.buildUrl(config.baseUrl, path),
            headers = mergeHeaders(options.headers, hasBody = body != null),
            body = body,
        )
        val timeout = options.timeout ?: config.timeout

        return Retry.withRetry(
            maxRetries = options.maxRetries ?: config.maxRetries,
            initialDelay = config.initialRetryDelay,
            sleeper = sleeper,
            jitter = jitter,
        ) {
            attempt(request, timeout)
        }
    }

    /** One attempt: no retry, a fresh timeout window, and the error mapping. */
    suspend fun attempt(request: HttpRequest, timeout: Duration): HttpResponse {
        val response = try {
            withTimeout(timeout) { transport.send(request) }
        } catch (e: TimeoutCancellationException) {
            // Checked before CancellationException — a timeout is a subclass of it.
            throw DeepIDVException.timeout("Request timed out after $timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepIDVException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.network("Network request failed: ${describe(e)}", cause = e)
        }

        if (response.status in 200..299) return response
        throw mapError(response.status, response.toRawResponse())
    }

    /**
     * Caller headers first, SDK headers last. Names that collide case-insensitively
     * with an SDK header are dropped rather than sent alongside it, so there is
     * exactly one `x-api-key` on the wire no matter what a caller passes.
     */
    fun mergeHeaders(callerHeaders: Map<String, String>?, hasBody: Boolean): Map<String, String> {
        val sdkHeaders = Auth.buildHeaders(config.apiKey, hasBody = hasBody)
        val reserved = sdkHeaders.keys.mapTo(mutableSetOf()) { it.lowercase() }
        return buildMap {
            callerHeaders?.forEach { (name, value) ->
                if (name.lowercase() !in reserved) put(name, value)
            }
            putAll(sdkHeaders)
        }
    }

    /** Maps an error status onto the typed error, pulling what it can from the body. */
    fun mapError(status: Int, raw: RawResponse): DeepIDVException {
        val message = extractErrorMessage(raw.body, status)
        val apiCode = extractApiCode(raw.body)
        return when (status) {
            400 -> DeepIDVException.validation(
                message,
                status = 400,
                rawResponse = raw,
                apiCode = apiCode,
            )
            401 -> DeepIDVException.authentication(message, config.apiKey, raw, apiCode)
            402 -> DeepIDVException.insufficientFunds(message, raw, apiCode)
            403 -> DeepIDVException.authorization(message, raw, apiCode)
            404 -> DeepIDVException.notFound(message, raw, apiCode)
            409 -> DeepIDVException.conflict(message, parseConflictInfo(raw.body), raw, apiCode)
            429 -> DeepIDVException.rateLimit(
                message,
                Retry.extractRetryAfter(raw, now()),
                raw,
                apiCode,
            )
            503 -> DeepIDVException.serviceUnavailable(message, raw, apiCode)
            else -> DeepIDVException.api(
                message,
                status = status,
                rawResponse = raw,
                apiCode = apiCode,
            )
        }
    }

    /**
     * Pulls a human-readable message out of an error body: a JSON object's
     * `message` then `error` field, otherwise the trimmed body when it is plain
     * text, otherwise the status alone. A JSON object carrying neither field
     * falls through to the status rather than printing raw JSON at a user.
     */
    fun extractErrorMessage(body: ByteArray?, status: Int): String {
        val text = body?.decodeToString().orEmpty()
        if (text.isBlank()) return "HTTP $status"

        val json = runCatching { DeepIDVJson.parseToJsonElement(text) }.getOrNull()
        if (json is JsonObject) {
            json.stringField("message")?.let { return it }
            json.stringField("error")?.let { return it }
            return "HTTP $status"
        }
        return text.trim().ifEmpty { "HTTP $status" }
    }

    /**
     * Reads the server's machine-readable `code` from an error body: the top-level
     * `code` of a JSON object, and only when it is a JSON string. Anything else —
     * plain text, HTML, an array, a numeric code — yields `null`.
     */
    private fun extractApiCode(body: ByteArray?): ApiErrorCode? {
        val text = body?.decodeToString()?.takeIf { it.isNotBlank() } ?: return null
        val json = runCatching { DeepIDVJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return null
        return json.stringField("code")?.let(::ApiErrorCode)
    }

    /**
     * Reads the conflict fields a 409 may carry. Never throws: a body that is not
     * a JSON object, or one missing every field, simply yields `null` so callers
     * can still branch on the conflict itself.
     */
    fun parseConflictInfo(body: ByteArray?): ConflictInfo? {
        val text = body?.decodeToString()?.takeIf { it.isNotBlank() } ?: return null
        val json = runCatching { DeepIDVJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return null

        val currentStep = (json["current_step"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.content
            ?.toIntOrNull()
        val stepId = json.stringField("step_id")
        val failureReason = json.stringField("failure_reason")

        if (!json.containsKey("current_step") && stepId == null && failureReason == null) {
            return null
        }
        return ConflictInfo(
            currentStep = currentStep,
            stepId = stepId,
            failureReason = failureReason,
        )
    }

    /** Encodes a request body. Runs before any I/O, so a failure is caller input. */
    inline fun <reified B> encode(body: B): ByteArray =
        try {
            DeepIDVJson.encodeToString(body).encodeToByteArray()
        } catch (e: SerializationException) {
            throw DeepIDVException.validation("Failed to encode request body", cause = e)
        }

    /**
     * Decodes a successful body. A 2xx the SDK cannot read is a contract
     * mismatch, not a blip, so it is reported as a non-retryable API error.
     * A `Unit` caller ignores the body entirely.
     */
    @Suppress("UNCHECKED_CAST")
    inline fun <reified T> decode(response: HttpResponse): T {
        if (T::class == Unit::class) return Unit as T
        val text = response.body?.decodeToString().orEmpty()
        return try {
            DeepIDVJson.decodeFromString<T>(text)
        } catch (e: IllegalArgumentException) {
            throw DeepIDVException.api(
                "Failed to decode response",
                status = response.status,
                rawResponse = response.toRawResponse(),
                cause = e,
            )
        }
    }
}

/** Returns the value of [name] when it is present and a JSON string. */
private fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A short cause description that never assumes an exception carries a message. */
private fun describe(e: Throwable): String = e.message ?: e::class.java.simpleName
