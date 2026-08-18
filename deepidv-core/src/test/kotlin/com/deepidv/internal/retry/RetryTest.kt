package com.deepidv.internal.retry

import com.deepidv.DeepIDVException
import com.deepidv.RawResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class RetryTest {

    // "Wed, 21 Oct 2015 07:28:00 GMT" as epoch milliseconds — the reference point
    // the HTTP-date cases measure against.
    private val referenceDate = "Wed, 21 Oct 2015 07:28:00 GMT"
    private val referenceMillis = 1_445_412_480_000L

    private fun retryAfterHeader(value: String) =
        RawResponse(status = 429, headers = mapOf("retry-after" to value), body = null)

    // MARK: retryable predicate

    @Test
    fun `transport failures and rate limits are always retryable`() {
        assertTrue(Retry.isRetryable(DeepIDVException.network("offline")))
        assertTrue(Retry.isRetryable(DeepIDVException.timeout("too slow")))
        assertTrue(Retry.isRetryable(DeepIDVException.rateLimit("slow down")))
    }

    @Test
    fun `api and service unavailable are retryable only at 5xx`() {
        assertTrue(Retry.isRetryable(DeepIDVException.api("boom", status = 500)))
        assertTrue(Retry.isRetryable(DeepIDVException.api("boom", status = 502)))
        assertTrue(Retry.isRetryable(DeepIDVException.serviceUnavailable("down")))

        assertFalse(Retry.isRetryable(DeepIDVException.api("teapot", status = 418)))
        assertFalse(Retry.isRetryable(DeepIDVException.api("no status", status = null)))
    }

    @Test
    fun `client errors are never retryable`() {
        listOf(
            DeepIDVException.validation("bad"),
            DeepIDVException.authentication("nope", "sk_live_abcd"),
            DeepIDVException.insufficientFunds("broke"),
            DeepIDVException.authorization("denied"),
            DeepIDVException.notFound("gone"),
            DeepIDVException.conflict("clash", null),
        ).forEach { assertFalse(Retry.isRetryable(it), "${it.kind} must not be retryable") }
    }

    @Test
    fun `the extension form agrees with the object form`() {
        val error = DeepIDVException.timeout("too slow")

        assertEquals(Retry.isRetryable(error), error.isRetryable())
    }

    // MARK: Retry-After parsing

    @Test
    fun `numeric retry-after is read as seconds`() {
        val now = Instant.fromEpochMilliseconds(referenceMillis)

        assertEquals(120.seconds, Retry.extractRetryAfter(retryAfterHeader("120"), now))
        assertEquals(0.seconds, Retry.extractRetryAfter(retryAfterHeader("0"), now))
    }

    @Test
    fun `negative retry-after clamps to zero`() {
        val now = Instant.fromEpochMilliseconds(referenceMillis)

        assertEquals(0.seconds, Retry.extractRetryAfter(retryAfterHeader("-5"), now))
    }

    @Test
    fun `http-date retry-after is the remaining time`() {
        val thirtySecondsBefore = Instant.fromEpochMilliseconds(referenceMillis - 30_000)

        assertEquals(
            30.seconds,
            Retry.extractRetryAfter(retryAfterHeader(referenceDate), thirtySecondsBefore),
        )
    }

    @Test
    fun `partial seconds round up`() {
        val justUnderThirty = Instant.fromEpochMilliseconds(referenceMillis - 29_500)

        assertEquals(
            30.seconds,
            Retry.extractRetryAfter(retryAfterHeader(referenceDate), justUnderThirty),
        )
    }

    @Test
    fun `http-date already in the past clamps to zero`() {
        val aMinuteAfter = Instant.fromEpochMilliseconds(referenceMillis + 60_000)

        assertEquals(
            0.seconds,
            Retry.extractRetryAfter(retryAfterHeader(referenceDate), aMinuteAfter),
        )
    }

    @Test
    fun `unparseable missing and absent retry-after all yield null`() {
        val now = Instant.fromEpochMilliseconds(referenceMillis)

        assertNull(Retry.extractRetryAfter(retryAfterHeader("not a date"), now))
        assertNull(Retry.extractRetryAfter(RawResponse(429, emptyMap(), null), now))
        assertNull(Retry.extractRetryAfter(null, now))
    }

    // MARK: delay computation

    @Test
    fun `retry-after wins over backoff and is capped at a minute`() {
        val within = DeepIDVException.rateLimit("slow", 5.seconds)
        val beyond = DeepIDVException.rateLimit("slow", 300.seconds)

        assertEquals(
            5.seconds,
            Retry.computeDelay(within, attempt = 7, initialDelay = 500.milliseconds) { 1.0 },
        )
        assertEquals(
            60.seconds,
            Retry.computeDelay(beyond, attempt = 0, initialDelay = 500.milliseconds) { 1.0 },
        )
    }

    @Test
    fun `full jitter picks a point inside the doubling window`() {
        val error = DeepIDVException.serviceUnavailable("down")

        // attempt 0 → 500ms window, attempt 3 → 4s window.
        assertEquals(500.milliseconds, delayFor(error, attempt = 0, jitter = 1.0))
        assertEquals(250.milliseconds, delayFor(error, attempt = 0, jitter = 0.5))
        assertEquals(Duration.ZERO, delayFor(error, attempt = 0, jitter = 0.0))
        assertEquals(4.seconds, delayFor(error, attempt = 3, jitter = 1.0))
        assertEquals(2.seconds, delayFor(error, attempt = 3, jitter = 0.5))
    }

    @Test
    fun `the backoff window stops growing at thirty seconds`() {
        val error = DeepIDVException.serviceUnavailable("down")

        assertEquals(30.seconds, delayFor(error, attempt = 10, jitter = 1.0))
        assertEquals(15.seconds, delayFor(error, attempt = 20, jitter = 0.5))
    }

    private fun delayFor(e: DeepIDVException, attempt: Int, jitter: Double): Duration =
        Retry.computeDelay(e, attempt, initialDelay = 500.milliseconds) { jitter }

    // MARK: the retry loop

    @Test
    fun `a first-try success never sleeps`() = runTest {
        val slept = mutableListOf<Duration>()
        var runs = 0

        val result = Retry.withRetry(
            maxRetries = 3,
            initialDelay = 500.milliseconds,
            sleeper = { slept += it },
            jitter = { 1.0 },
        ) {
            runs++
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(1, runs)
        assertTrue(slept.isEmpty())
    }

    @Test
    fun `a retryable failure exhausts the budget then rethrows the last error`() = runTest {
        val slept = mutableListOf<Duration>()
        var runs = 0

        val thrown = assertFailsWith<DeepIDVException> {
            Retry.withRetry(
                maxRetries = 2,
                initialDelay = 500.milliseconds,
                sleeper = { slept += it },
                jitter = { 1.0 },
            ) {
                runs++
                throw DeepIDVException.api("attempt $runs", status = 500)
            }
        }

        assertEquals(3, runs)
        assertEquals("attempt 3", thrown.message)
        assertEquals(listOf(500.milliseconds, 1.seconds), slept)
    }

    @Test
    fun `a non-retryable failure is thrown on the first attempt`() = runTest {
        val slept = mutableListOf<Duration>()
        var runs = 0

        assertFailsWith<DeepIDVException> {
            Retry.withRetry(
                maxRetries = 3,
                initialDelay = 500.milliseconds,
                sleeper = { slept += it },
                jitter = { 1.0 },
            ) {
                runs++
                throw DeepIDVException.validation("bad input")
            }
        }

        assertEquals(1, runs)
        assertTrue(slept.isEmpty())
    }

    @Test
    fun `a rate limit sleeps for the interval the server asked for`() = runTest {
        val slept = mutableListOf<Duration>()
        var runs = 0

        val result = Retry.withRetry(
            maxRetries = 3,
            initialDelay = 500.milliseconds,
            sleeper = { slept += it },
            jitter = { 1.0 },
        ) {
            runs++
            if (runs == 1) throw DeepIDVException.rateLimit("slow down", 7.seconds)
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(listOf(7.seconds), slept)
    }

    @Test
    fun `a transient failure recovers without consuming the whole budget`() = runTest {
        val slept = mutableListOf<Duration>()
        var runs = 0

        val result = Retry.withRetry(
            maxRetries = 3,
            initialDelay = 500.milliseconds,
            sleeper = { slept += it },
            jitter = { 1.0 },
        ) {
            runs++
            if (runs < 3) throw DeepIDVException.network("offline")
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(3, runs)
        assertEquals(listOf(500.milliseconds, 1.seconds), slept)
    }

    @Test
    fun `zero retries means a single attempt`() = runTest {
        var runs = 0

        assertFailsWith<DeepIDVException> {
            Retry.withRetry(
                maxRetries = 0,
                initialDelay = 500.milliseconds,
                sleeper = { },
                jitter = { 1.0 },
            ) {
                runs++
                throw DeepIDVException.serviceUnavailable("down")
            }
        }

        assertEquals(1, runs)
    }

    @Test
    fun `a foreign throwable is not retried`() = runTest {
        var runs = 0

        assertFailsWith<IllegalStateException> {
            Retry.withRetry(
                maxRetries = 3,
                initialDelay = 500.milliseconds,
                sleeper = { },
                jitter = { 1.0 },
            ) {
                runs++
                throw IllegalStateException("something else entirely")
            }
        }

        assertEquals(1, runs)
    }

    @Test
    fun `cancellation is not retried`() = runTest {
        var runs = 0

        assertFailsWith<CancellationException> {
            Retry.withRetry(
                maxRetries = 3,
                initialDelay = 500.milliseconds,
                sleeper = { },
                jitter = { 1.0 },
            ) {
                runs++
                throw CancellationException("cancelled")
            }
        }

        assertEquals(1, runs)
    }
}
