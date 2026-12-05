package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * How long to wait before the next classifier call. Calls go one at a time, at
 * least [MINIMUM_INTERVAL] apart from start to start, with extra backoff after
 * some failures. Pure, so the schedule is testable.
 */
@InternalDeepIDVApi
class DetectPacing {

    /** The current backoff. */
    var backoff: Duration = Duration.ZERO
        private set

    /** Records how the last call ended. */
    fun record(response: DetectResponse) {
        val failure = when (response) {
            is DetectResponse.Answer -> {
                backoff = Duration.ZERO
                return
            }
            is DetectResponse.Failure -> response.failure
        }
        backoff = when (val reason = failure.reason) {
            is DetectFailure.Reason.RateLimited -> {
                val doubled = minOf(RATE_LIMIT_MAX, maxOf(RATE_LIMIT_INITIAL, backoff * 2))
                maxOf(doubled, minOf(reason.retryAfter ?: Duration.ZERO, RATE_LIMIT_MAX))
            }
            DetectFailure.Reason.Unavailable,
            DetectFailure.Reason.Failed,
            -> if (failure.status in RETRY_WAIT_STATUSES) RETRY_WAIT else Duration.ZERO
        }
    }

    /** How long to wait before the next call, given how long the last one took. */
    fun wait(afterCallTaking: Duration): Duration =
        maxOf(MINIMUM_INTERVAL - afterCallTaking, backoff, Duration.ZERO)

    companion object {
        /** At most one call this often. */
        val MINIMUM_INTERVAL: Duration = 500.milliseconds

        /** After a rate limit the backoff doubles from this… */
        val RATE_LIMIT_INITIAL: Duration = 1.seconds

        /** …up to this. */
        val RATE_LIMIT_MAX: Duration = 4.seconds

        /** After a network error, timeout or unavailable gateway. */
        val RETRY_WAIT: Duration = 2.seconds

        private val RETRY_WAIT_STATUSES = setOf(0, 502, 503, 504)
    }
}
