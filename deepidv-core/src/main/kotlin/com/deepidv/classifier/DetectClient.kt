package com.deepidv.classifier

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.http.RequestOptions
import com.deepidv.internal.models.classifier.DetectAnswerWire
import com.deepidv.internal.models.classifier.DetectRequestWire
import com.deepidv.internal.models.classifier.toDetectAnswer
import com.deepidv.internal.services.workflow.requireSessionId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException

/**
 * Sends one frame to the session's document classifier.
 *
 * The frame goes to the API host the SDK already uses, under the session, with
 * the same `x-api-key` as every other session call.
 *
 * It never retries: the sampler paces calls and backs off on its own
 * ([DetectPacing]). A failure comes back as a value, not a throw, so a broken
 * classifier can never break capture. The only throw is cancellation.
 *
 * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION] on
 *   construction when the session id is blank.
 */
@InternalDeepIDVApi
class DetectClient internal constructor(
    private val api: ApiClient,
    private val sessionId: String,
) {
    init {
        requireSessionId(sessionId)
    }

    val path: String
        get() = "/v1/sessions/${Auth.encodePathSegment(sessionId)}/id-capture/detect"

    /** Posts one frame. Throws only [CancellationException]. */
    suspend fun detect(request: DetectRequest): DetectResponse = try {
        val answer = api.post<DetectRequestWire, DetectAnswerWire>(
            path = path,
            body = DetectRequestWire.from(request),
            options = RequestOptions(timeout = TIMEOUT, maxRetries = 0),
        ).toDetectAnswer()
        DetectResponse.Answer(answer)
    } catch (e: CancellationException) {
        throw e
    } catch (e: DeepIDVException) {
        if (e.kind == DeepIDVException.Kind.CANCELLED) throw CancellationException()
        DetectResponse.Failure(DetectFailure.from(e))
    } catch (e: Throwable) {
        DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed))
    }

    companion object {
        /**
         * Per-call timeout. A late answer is worth little, since the card has moved
         * on, and the scan falls back to on-device checks without it.
         */
        val TIMEOUT: Duration = 8.seconds
    }
}
