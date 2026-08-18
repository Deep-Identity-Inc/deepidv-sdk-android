@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.services

import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.models.EmptyBody
import com.deepidv.internal.models.FaceLivenessResultWire
import com.deepidv.internal.models.LivenessSessionWire
import com.deepidv.internal.models.toResult
import com.deepidv.internal.models.toSession
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * Opens liveness sessions and reads their verdicts back.
 *
 * HTTP and nothing else. The camera, the streaming challenge and the detector UI
 * all live a module away, which is what makes every branch below reachable from
 * a plain JVM test with a stubbed transport.
 *
 * [pollSleeper] is a seam of its own rather than the one [ApiClient] uses for
 * retry: the two are counting different things, and a test that wants to assert
 * the poll schedule should not have to disentangle it from backoff.
 */
internal class FaceLivenessService(
    private val api: ApiClient,
    private val pollSleeper: suspend (Duration) -> Unit = { delay(it) },
    private val pollInterval: Duration = 1.5.seconds,
    private val pollTimeout: Duration = 20.seconds,
) {

    /**
     * Mints a session and the credentials that go with it.
     *
     * Standalone sessions are billed per use, so this is the one call in the
     * pair that can come back 402 — it surfaces as
     * [DeepIDVException.Kind.INSUFFICIENT_FUNDS] like any other.
     */
    suspend fun createSession(): LivenessSession =
        api.post<EmptyBody, LivenessSessionWire>(path = SESSIONS_PATH, body = EmptyBody).toSession()

    /**
     * Reads the verdict for [livenessSessionId], waiting for it if it is not
     * ready yet.
     *
     * The detector's completion callback carries no score — by design, the
     * verdict is only ever the server's to give — so the result is polled here
     * instead. The cap matters: the server reports anything it cannot classify
     * as still in progress, so without one a session that will never resolve
     * would be waited on forever.
     *
     * [confidenceThreshold] is only sent when the caller overrode it, leaving
     * the server on its own default otherwise. It is checked before the session
     * is touched so a typo cannot cost a credit.
     */
    suspend fun fetchResult(
        livenessSessionId: String,
        confidenceThreshold: Int? = null,
    ): FaceLivenessResult {
        if (confidenceThreshold != null && confidenceThreshold !in VALID_THRESHOLDS) {
            throw DeepIDVException.validation("confidenceThreshold must be between 1 and 100.")
        }

        val path = "$SESSIONS_PATH/$livenessSessionId/result" +
            (confidenceThreshold?.let { "?confidence_threshold=$it" } ?: "")

        // Checked before sleeping rather than after, so the last wait that would
        // overrun the cap is never taken and the elapsed time stays honest.
        var elapsed = Duration.ZERO
        while (true) {
            val result = api.get<FaceLivenessResultWire>(path).toResult()
            if (result.status != FaceLivenessResult.Status.IN_PROGRESS) return result

            if (elapsed + pollInterval > pollTimeout) {
                throw DeepIDVException.timeout(
                    "Face-liveness result still in progress after ${pollTimeout.inWholeSeconds}s",
                )
            }
            pollSleeper(pollInterval)
            elapsed += pollInterval
        }
    }

    private companion object {
        const val SESSIONS_PATH = "/v1/face/liveness/sessions"

        // Zero is excluded deliberately: a face the check decides is a spoof is
        // reported with a confidence of zero, so a threshold of zero would pass
        // every one of them.
        val VALID_THRESHOLDS = 1..100
    }
}
