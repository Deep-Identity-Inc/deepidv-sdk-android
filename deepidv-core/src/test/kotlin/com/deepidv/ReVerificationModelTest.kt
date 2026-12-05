package com.deepidv

import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.models.reverification.ReVerificationSessionWire
import com.deepidv.internal.models.reverification.ReVerifyOutcomeWire
import com.deepidv.internal.models.reverification.toOutcome
import com.deepidv.internal.models.reverification.toSession
import com.deepidv.internal.services.testConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

// Decodes the way the service does: through ApiClient.decode, then the mapper,
// so a strict decode failure surfaces exactly as it would on the wire.
private val decoder = ApiClient(config = testConfig(), transport = HttpTransportStub())

private fun ok(json: String) = HttpResponse(status = 200, headers = emptyMap(), body = json.encodeToByteArray())

private fun decodeSession(json: String): ReVerificationSession =
    decoder.decode<ReVerificationSessionWire>(ok(json)).toSession()

private fun decodeOutcome(json: String): ReVerifyOutcome =
    decoder.decode<ReVerifyOutcomeWire>(ok(json)).toOutcome()

private fun outcomeJson(
    decision: String,
    failed: Int = 0,
    max: Int = 3,
    status: String = "SUCCEEDED",
    confidence: String = "91.2",
    extra: String = "",
): String =
    """
    {"decision":"$decision","failed_attempts":$failed,"max_attempts":$max,
     "liveness":{"status":"$status","confidence":$confidence}$extra}
    """

private fun assertDecodeFailure(block: () -> Unit) {
    val error = assertFailsWith<DeepIDVException> { block() }
    assertEquals(DeepIDVException.Kind.API, error.kind)
}

class ReVerificationModelTest {

    // ReVerificationSession

    // iOS: sessionFlattensNestedChallengeType
    @Test
    fun `a session flattens its nested challenge type`() {
        for (challengeType in listOf(ChallengeType.FACE_MOVEMENT, ChallengeType.FACE_MOVEMENT_AND_LIGHT)) {
            val session = decodeSession(
                """
                {"re_verification_id":"rv-1","workflow_id":"wf-1","status":"PENDING",
                 "expires_at":"2026-09-24T12:15:00.000Z",
                 "liveness":{"challenge_type":"${challengeType.wireValue}"}}
                """,
            )

            assertEquals(
                ReVerificationSession(
                    reVerificationId = "rv-1",
                    workflowId = "wf-1",
                    status = "PENDING",
                    expiresAt = "2026-09-24T12:15:00.000Z",
                    livenessChallengeType = challengeType,
                ),
                session,
            )
        }
    }

    // iOS: sessionWithoutLivenessFailsToDecode
    @Test
    fun `a session without liveness fails to decode`() = assertDecodeFailure {
        decodeSession(
            """
            {"re_verification_id":"rv-1","workflow_id":"wf-1","status":"PENDING",
             "expires_at":"2026-09-24T12:15:00.000Z"}
            """,
        )
    }

    // iOS: sessionWithUnknownChallengeTypeFailsToDecode
    @Test
    fun `a session with an unknown challenge type fails to decode`() = assertDecodeFailure {
        decodeSession(
            """
            {"re_verification_id":"rv-1","workflow_id":"wf-1","status":"PENDING",
             "expires_at":"2026-09-24T12:15:00.000Z",
             "liveness":{"challenge_type":"SomethingElse"}}
            """,
        )
    }

    // ReVerifyOutcome

    // iOS: verifiedOutcomeCarriesUserAndOriginalSession
    @Test
    fun `a verified outcome carries the user and the original session`() {
        val outcome = decodeOutcome(
            outcomeJson(
                decision = "verified",
                failed = 1,
                extra = ""","user_id":"user-1","original_session_id":"sess-orig"""",
            ),
        )

        assertEquals(
            ReVerifyOutcome(
                decision = ReVerifyDecision.VERIFIED,
                attempts = ReVerifyAttempts(failed = 1, max = 3),
                livenessStatus = FaceLivenessResult.Status.SUCCEEDED,
                livenessConfidence = 91.2,
                userId = "user-1",
                originalSessionId = "sess-orig",
            ),
            outcome,
        )
        assertEquals(2, outcome.attemptsRemaining)
    }

    // iOS: nonVerifiedOutcomeHasNoUserOrOriginalSession
    @Test
    fun `a non-verified outcome has no user or original session`() {
        val rows = listOf(
            Triple("retry", ReVerifyDecision.RETRY, "SUCCEEDED" to FaceLivenessResult.Status.SUCCEEDED),
            Triple("retry_liveness", ReVerifyDecision.RETRY_LIVENESS, "FAILED" to FaceLivenessResult.Status.FAILED),
            Triple("failed", ReVerifyDecision.FAILED, "SUCCEEDED" to FaceLivenessResult.Status.SUCCEEDED),
        )
        for ((wire, decision, statusPair) in rows) {
            val (wireStatus, status) = statusPair
            val outcome = decodeOutcome(outcomeJson(decision = wire, status = wireStatus))

            assertEquals(decision, outcome.decision, wire)
            assertEquals(status, outcome.livenessStatus, wire)
            assertNull(outcome.userId, wire)
            assertNull(outcome.originalSessionId, wire)
        }
    }

    // iOS: nullConfidenceDecodesAsNil
    @Test
    fun `a null confidence decodes as null`() {
        val outcome = decodeOutcome(
            outcomeJson(decision = "retry_liveness", status = "FAILED", confidence = "null"),
        )

        assertEquals(FaceLivenessResult.Status.FAILED, outcome.livenessStatus)
        assertNull(outcome.livenessConfidence)
    }

    // iOS: attemptsRemainingClampsAtZero
    @Test
    fun `attempts remaining clamps at zero`() {
        val rows = listOf((0 to 3) to 3, (2 to 3) to 1, (3 to 3) to 0, (5 to 3) to 0)
        for ((counters, remaining) in rows) {
            val (failed, max) = counters
            val outcome = decodeOutcome(outcomeJson(decision = "retry", failed = failed, max = max))

            assertEquals(ReVerifyAttempts(failed = failed, max = max), outcome.attempts)
            assertEquals(remaining, outcome.attemptsRemaining, "$failed/$max")
        }
    }

    // iOS: unknownDecisionFailsToDecode
    @Test
    fun `an unknown decision fails to decode`() = assertDecodeFailure {
        decodeOutcome(outcomeJson(decision = "maybe"))
    }

    // iOS: missingAttemptCountersFailToDecode
    @Test
    fun `missing attempt counters fail to decode`() = assertDecodeFailure {
        decodeOutcome("""{"decision":"retry","liveness":{"status":"SUCCEEDED","confidence":90}}""")
    }

    @Test
    fun `a missing liveness status fails to decode`() = assertDecodeFailure {
        decodeOutcome("""{"decision":"retry","failed_attempts":0,"max_attempts":3,"liveness":{"confidence":90}}""")
    }

    // ReVerifyResult

    @Test
    fun `reverify result reasons compare by value`() {
        val disabled = ReVerifyResult.Failed(
            ReVerifyResult.FailureReason.NotEligible(ReVerifyResult.NotEligibleReason.DISABLED),
        )

        assertEquals(
            ReVerifyResult.Failed(
                ReVerifyResult.FailureReason.NotEligible(ReVerifyResult.NotEligibleReason.DISABLED),
            ),
            disabled,
        )
        assertNotEquals<ReVerifyResult>(ReVerifyResult.Failed(ReVerifyResult.FailureReason.Expired), disabled)
        assertEquals(
            ReVerifyResult.Verified("rv-1", "sess-orig", "user-1"),
            ReVerifyResult.Verified("rv-1", "sess-orig", "user-1"),
        )
    }
}
