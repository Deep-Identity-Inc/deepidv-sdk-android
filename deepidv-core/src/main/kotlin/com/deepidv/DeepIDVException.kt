package com.deepidv

import kotlin.time.Duration

/**
 * deepidv error types.
 *
 * One class, not a sealed hierarchy: callers branch on [kind] in a `when`, and
 * the shared HTTP context ([status], [code], [rawResponse]) lives in one place
 * instead of being duplicated across a dozen subclasses. Adding a [Kind] entry
 * later is source-compatible for anyone whose `when` has an `else` branch.
 *
 * Instances are built through the factories on the companion — the constructor
 * is `internal` so the set of well-formed errors stays closed.
 *
 * The API key is never a field here and never appears in [message] verbatim; see
 * [redactApiKey] for the form used wherever a key would otherwise be referenced.
 */
class DeepIDVException internal constructor(
    /** The error category callers branch on. */
    val kind: Kind,
    /** Human-readable message, taken from the response body where possible. */
    override val message: String,
    /** HTTP status, when the error came from a response. */
    val status: Int? = null,
    /** Machine-readable code, e.g. `"rate_limit_error"`. */
    val code: String? = null,
    /**
     * The server's machine-readable reason for refusing the request, read from
     * the error body's top-level `code` when it is a string. `null` for errors
     * the SDK raised itself and for bodies that carry no such code.
     */
    val apiCode: ApiErrorCode? = null,
    /** Raw response captured for debugging. */
    val rawResponse: RawResponse? = null,
    /** How long to wait before retrying. Populated only for [Kind.RATE_LIMIT]. */
    val retryAfter: Duration? = null,
    /** Parsed 409 body fields. Populated only for [Kind.CONFLICT]. */
    val conflict: ConflictInfo? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** The exhaustive set of error categories. */
    enum class Kind {
        /** 400 — the request was rejected, or a caller input failed local validation. */
        VALIDATION,

        /** 401 — the API key was missing, malformed or rejected. */
        AUTHENTICATION,

        /** 402 — the pre-flight funds or subscription gate failed. */
        INSUFFICIENT_FUNDS,

        /** 403 — authenticated, but not allowed to do this. */
        AUTHORIZATION,

        /** 404 — no such resource. */
        NOT_FOUND,

        /** 409 — workflow progression conflict; see [conflict]. */
        CONFLICT,

        /** 429 — rate limited; see [retryAfter]. */
        RATE_LIMIT,

        /** 503 — the service is temporarily unavailable. */
        SERVICE_UNAVAILABLE,

        /** Any other 4xx/5xx, and 2xx bodies that fail to decode. */
        API,

        /** Transport-level failure: DNS, connection refused, socket hang-up. */
        NETWORK,

        /** A per-attempt timeout fired. */
        TIMEOUT,

        /** Camera access was denied or restricted. */
        CAMERA_PERMISSION_DENIED,

        /** The user backed out of a capture flow — not a failure. */
        CANCELLED,

        /** The camera errored and produced no usable frame. */
        CAPTURE_FAILED,

        /**
         * The liveness provider — the Amplify UI detector and the Rekognition
         * stream behind it — failed in a way the SDK does not own: the face
         * never matched the oval in time, the socket closed, the session timed
         * out. Not retryable; the cause is retained.
         */
        FACE_LIVENESS_PROVIDER_ERROR,

        /**
         * An iGaming anti-cheat check returned a "block" verdict and ended the
         * guided flow.
         *
         * Only the guided flow produces this; headless `checkAntiCheat` returns a
         * block as a normal result.
         */
        ANTI_CHEAT_BLOCKED,
    }

    /**
     * Renders only the diagnostic fields. Headers, bodies and API keys are
     * deliberately excluded so an exception can be printed anywhere.
     */
    override fun toString(): String = buildString {
        append("DeepIDVException(kind=").append(kind)
        code?.let { append(", code=").append(it) }
        apiCode?.let { append(", apiCode=").append(it.value) }
        status?.let { append(", status=").append(it) }
        append(", message=").append(message).append(')')
    }

    companion object {
        /**
         * 400 Bad Request, and locally-detected caller input problems. [status]
         * is `null` by default: a file that failed a local check never touched
         * the network, so it has no HTTP status to report. The API client passes
         * 400 explicitly when the server rejected the request.
         */
        fun validation(
            message: String,
            status: Int? = null,
            rawResponse: RawResponse? = null,
            cause: Throwable? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.VALIDATION,
            message = message,
            status = status,
            code = "validation_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
            cause = cause,
        )

        /**
         * 401 Unauthorized. The key is folded into the message in redacted form —
         * enough to tell two keys apart in a support thread, never enough to use.
         */
        fun authentication(
            message: String,
            apiKey: String,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.AUTHENTICATION,
            message = "$message (api key: ${redactApiKey(apiKey)})",
            status = 401,
            code = "authentication_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
        )

        /** 402 Payment Required. */
        fun insufficientFunds(
            message: String,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.INSUFFICIENT_FUNDS,
            message = message,
            status = 402,
            code = "insufficient_funds_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
        )

        /** 403 Forbidden. */
        fun authorization(
            message: String,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.AUTHORIZATION,
            message = message,
            status = 403,
            code = "authorization_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
        )

        /** 404 Not Found. */
        fun notFound(
            message: String,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.NOT_FOUND,
            message = message,
            status = 404,
            code = "not_found_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
        )

        /** 409 Conflict. [info] is absent when the body was not parseable JSON. */
        fun conflict(
            message: String,
            info: ConflictInfo? = null,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.CONFLICT,
            message = message,
            status = 409,
            code = "conflict_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
            conflict = info,
        )

        /** 429 Too Many Requests. [retryAfter] comes from the `Retry-After` header. */
        fun rateLimit(
            message: String,
            retryAfter: Duration? = null,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.RATE_LIMIT,
            message = message,
            status = 429,
            code = "rate_limit_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
            retryAfter = retryAfter,
        )

        /** 503 Service Unavailable. */
        fun serviceUnavailable(
            message: String,
            rawResponse: RawResponse? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.SERVICE_UNAVAILABLE,
            message = message,
            status = 503,
            code = "service_unavailable_error",
            apiCode = apiCode,
            rawResponse = rawResponse,
        )

        /**
         * Any other 4xx/5xx, plus 2xx bodies that fail to decode. [code] is
         * overridable so the uploader can distinguish `upload_url_expired` from a
         * generic upload failure.
         */
        fun api(
            message: String,
            status: Int? = null,
            code: String = "api_error",
            rawResponse: RawResponse? = null,
            cause: Throwable? = null,
            apiCode: ApiErrorCode? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.API,
            message = message,
            status = status,
            code = code,
            apiCode = apiCode,
            rawResponse = rawResponse,
            cause = cause,
        )

        /** Transport-level failure. */
        fun network(message: String, cause: Throwable? = null): DeepIDVException =
            DeepIDVException(
                kind = Kind.NETWORK,
                message = message,
                code = "network_error",
                cause = cause,
            )

        /** A per-attempt timeout fired. */
        fun timeout(message: String): DeepIDVException = DeepIDVException(
            kind = Kind.TIMEOUT,
            message = message,
            code = "timeout_error",
        )

        /** Camera access denied or restricted. */
        fun cameraPermissionDenied(message: String): DeepIDVException = DeepIDVException(
            kind = Kind.CAMERA_PERMISSION_DENIED,
            message = message,
            code = "camera_permission_denied_error",
        )

        /** The user backed out of a capture flow. */
        fun cancelled(message: String): DeepIDVException = DeepIDVException(
            kind = Kind.CANCELLED,
            message = message,
            code = "cancelled_error",
        )

        /**
         * The camera produced no usable frame. [cause] carries the underlying
         * encoder or camera failure when there was one, so a capture that broke
         * three layers down is still traceable from the error a host catches.
         */
        fun captureFailed(message: String, cause: Throwable? = null): DeepIDVException =
            DeepIDVException(
                kind = Kind.CAPTURE_FAILED,
                message = message,
                code = "capture_failed_error",
                cause = cause,
            )

        /**
         * The liveness provider failed on its own terms. Named for the role
         * rather than for Amplify, so swapping the provider out later does not
         * mean renaming a kind hosts are already branching on.
         *
         * [message] is the provider's own wording, which is more specific than
         * anything the SDK could substitute for it.
         */
        fun faceLivenessProviderError(
            message: String,
            cause: Throwable? = null,
        ): DeepIDVException = DeepIDVException(
            kind = Kind.FACE_LIVENESS_PROVIDER_ERROR,
            message = message,
            code = "face_liveness_provider_error",
            cause = cause,
        )

        /**
         * The guided flow ended because an iGaming anti-cheat check returned a
         * "block" verdict. Raised by the SDK, so it carries no status.
         */
        fun antiCheatBlocked(message: String): DeepIDVException = DeepIDVException(
            kind = Kind.ANTI_CHEAT_BLOCKED,
            message = message,
            code = "anti_cheat_blocked_error",
        )

        /**
         * The SDK's own refusal to resume a session that has already reached a
         * terminal state. Shaped like a server 409 carrying `SESSION_TERMINAL` so
         * callers branch on it the same way, but no request was made: it has no
         * status, no raw response, and an empty [ConflictInfo].
         */
        internal fun sessionTerminal(): DeepIDVException = DeepIDVException(
            kind = Kind.CONFLICT,
            message = "The session has already finished and cannot be resumed.",
            code = "conflict_error",
            apiCode = ApiErrorCode.SESSION_TERMINAL,
            conflict = ConflictInfo(currentStep = null, stepId = null, failureReason = null),
        )
    }
}

/**
 * Parsed body of a workflow 409 response.
 *
 * Every field is optional: 409 bodies vary by cause and may not be JSON at all,
 * and a missing field must never turn a conflict into a parse failure.
 */
data class ConflictInfo(
    /** Zero-based index of the step the server considers current. */
    val currentStep: Int? = null,
    /** The step id the server expected, or the one that was submitted. */
    val stepId: String? = null,
    /** Machine-readable reason, e.g. `FACE_LIVENESS_RESULT_NOT_READY`. */
    val failureReason: String? = null,
)

/**
 * The raw HTTP response captured on an error, for debugging.
 *
 * [headers] keys are lowercased so case-insensitive lookups such as
 * `"retry-after"` work without re-scanning the map.
 */
data class RawResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray?,
) {
    // equals/hashCode are hand-written rather than generated: the generated pair
    // would compare `body` by identity, so two responses with byte-identical
    // bodies would not be equal.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawResponse) return false
        if (status != other.status) return false
        if (headers != other.headers) return false
        return body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }

    override fun toString(): String =
        "RawResponse(status=$status, headers=${headers.keys}, bodyBytes=${body?.size ?: 0})"
}

/**
 * Redacts an API key down to its last four characters, or `"****"` when the key
 * is too short for even that to be safe.
 *
 * This is the only form in which a key may appear in a message, a `toString`, or
 * anything else that can be printed.
 */
internal fun redactApiKey(key: String): String =
    if (key.length <= 4) "****" else "sk_...${key.takeLast(4)}"
