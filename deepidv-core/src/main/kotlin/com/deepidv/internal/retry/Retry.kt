package com.deepidv.internal.retry

import com.deepidv.DeepIDVException
import com.deepidv.RawResponse
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Backoff policy shared by API requests and S3 uploads. */
internal object Retry {

    /** Ceiling on a server-requested delay, so a bad `Retry-After` can't park a caller for minutes. */
    val RETRY_AFTER_CAP: Duration = 60.seconds

    /** Ceiling on the exponential window before jitter is applied. */
    val MAX_BACKOFF: Duration = 30.seconds

    /** The RFC 1123 form `Retry-After` may use instead of a seconds count. */
    private const val HTTP_DATE_PATTERN = "EEE, dd MMM yyyy HH:mm:ss zzz"

    /**
     * Whether an error is worth another attempt.
     *
     * Transport failures, timeouts and rate limits always are. `api` and
     * `serviceUnavailable` are only retried at 5xx — a 4xx means the request
     * itself is wrong, and replaying it just burns the retry budget. Everything
     * else, including validation and conflict, is terminal.
     */
    fun isRetryable(e: DeepIDVException): Boolean = when (e.kind) {
        DeepIDVException.Kind.NETWORK,
        DeepIDVException.Kind.TIMEOUT,
        DeepIDVException.Kind.RATE_LIMIT,
        -> true

        DeepIDVException.Kind.API,
        DeepIDVException.Kind.SERVICE_UNAVAILABLE,
        -> (e.status ?: 0) >= 500

        else -> false
    }

    /**
     * Reads the `Retry-After` header, in either of its two legal forms: a delay
     * in seconds, or an absolute HTTP date. A date already in the past, or a
     * negative seconds count, yields zero rather than a negative delay.
     *
     * [now] is passed in rather than read from the clock so the date branch is
     * testable without waiting.
     */
    fun extractRetryAfter(raw: RawResponse?, now: Instant): Duration? {
        val value = raw?.headers?.get("retry-after")?.trim() ?: return null

        value.toDoubleOrNull()?.let { seconds -> return maxOf(0.0, seconds).seconds }

        val date = try {
            httpDateFormat().parse(value)
        } catch (_: ParseException) {
            null
        } ?: return null

        val remainingMillis = date.time - now.toEpochMilliseconds()
        return maxOf(0L, ceil(remainingMillis / 1000.0).toLong()).seconds
    }

    /**
     * How long to wait before attempt `attempt + 1`.
     *
     * A server-supplied `Retry-After` wins outright, capped. Otherwise it is full
     * jitter: the window doubles each attempt up to the cap, and the actual delay
     * is a uniform point inside it — clients that failed together do not come
     * back together.
     */
    fun computeDelay(
        e: DeepIDVException,
        attempt: Int,
        initialDelay: Duration,
        jitter: () -> Double,
    ): Duration {
        e.retryAfter?.let { return minOf(it, RETRY_AFTER_CAP) }

        val window = minOf(initialDelay * 2.0.pow(attempt), MAX_BACKOFF)
        return window * jitter()
    }

    /**
     * Runs [op], retrying transient failures with backoff. `op` runs at most
     * `maxRetries + 1` times; when the budget is exhausted the last error is
     * rethrown, not a synthetic one.
     *
     * Only a retryable [DeepIDVException] is retried. Cancellation and any other
     * throwable propagate immediately — retrying a cancelled call would ignore
     * the cancellation, and retrying an unknown failure would replay a request
     * whose safety the SDK cannot reason about.
     */
    suspend fun <T> withRetry(
        maxRetries: Int,
        initialDelay: Duration,
        sleeper: suspend (Duration) -> Unit,
        jitter: () -> Double,
        op: suspend () -> T,
    ): T {
        var attempt = 0
        while (true) {
            try {
                return op()
            } catch (e: DeepIDVException) {
                if (!isRetryable(e) || attempt >= maxRetries) throw e
                sleeper(computeDelay(e, attempt, initialDelay, jitter))
                attempt++
            }
        }
    }

    // Built per call rather than shared: SimpleDateFormat is mutable and not
    // thread-safe, and parsing a header is far cheaper than the contention a
    // shared instance would need guarding against.
    private fun httpDateFormat(): SimpleDateFormat =
        SimpleDateFormat(HTTP_DATE_PATTERN, Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
            isLenient = false
        }
}

/** Convenience form of [Retry.isRetryable] for call sites that already hold the error. */
internal fun DeepIDVException.isRetryable(): Boolean = Retry.isRetryable(this)
