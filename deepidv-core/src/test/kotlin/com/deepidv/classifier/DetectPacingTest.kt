package com.deepidv.classifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private fun failedResponse(
    status: Int,
    reason: DetectFailure.Reason = DetectFailure.Reason.Failed,
): DetectResponse = DetectResponse.Failure(DetectFailure(status, reason))

class DetectPacingTest {

    // iOS: callsGoAtMostTwiceASecond
    @Test
    fun `calls go at most twice a second`() {
        val pacing = DetectPacing()
        assertEquals(400.milliseconds, pacing.wait(afterCallTaking = 100.milliseconds))
        assertEquals(Duration.ZERO, pacing.wait(afterCallTaking = 900.milliseconds))
    }

    // iOS: aRateLimitBacksOffOneTwoFourSeconds
    @Test
    fun `a rate limit backs off one, two, four seconds`() {
        val pacing = DetectPacing()
        val waits = (0 until 4).map {
            pacing.record(failedResponse(429, DetectFailure.Reason.RateLimited(null)))
            pacing.wait(afterCallTaking = Duration.ZERO)
        }
        assertEquals(listOf(1.seconds, 2.seconds, 4.seconds, 4.seconds), waits)
        pacing.record(DetectResponse.Answer(DetectAnswer(present = false)))
        assertEquals(DetectPacing.MINIMUM_INTERVAL, pacing.wait(afterCallTaking = Duration.ZERO))
    }

    // iOS: aRateLimitHonoursRetryAfterUpToTheCap
    @Test
    fun `a rate limit honours Retry-After up to the cap`() {
        val pacing = DetectPacing()
        pacing.record(failedResponse(429, DetectFailure.Reason.RateLimited(3.seconds)))
        assertEquals(3.seconds, pacing.backoff)
        pacing.record(failedResponse(429, DetectFailure.Reason.RateLimited(60.seconds)))
        assertEquals(4.seconds, pacing.backoff)
    }

    // iOS: aNetworkErrorOrGatewayFailureWaitsTwoSeconds
    @Test
    fun `a network error or gateway failure waits two seconds`() {
        listOf(0, 502, 503, 504).forEach { status ->
            val pacing = DetectPacing()
            pacing.record(failedResponse(status))
            assertEquals(2.seconds, pacing.wait(afterCallTaking = 300.milliseconds), "status $status")
        }
    }

    // iOS: otherFailuresKeepTheNormalPace
    @Test
    fun `other failures keep the normal pace`() {
        val pacing = DetectPacing()
        pacing.record(failedResponse(400))
        assertEquals(300.milliseconds, pacing.wait(afterCallTaking = 200.milliseconds))
    }
}
