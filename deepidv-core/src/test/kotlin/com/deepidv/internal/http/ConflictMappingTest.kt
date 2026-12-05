package com.deepidv.internal.http

import com.deepidv.ApiErrorCode
import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.internal.retry.Retry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlinx.coroutines.test.runTest

/**
 * The workflow endpoints answer 409 for four different reasons, and the screen
 * branches on which. This pins each body shape to the fields it produces.
 */
class ConflictMappingTest {

    private val slept = mutableListOf<Duration>()

    private fun conflict(body: String): DeepIDVException = DeepIDVException.conflict(
        message = "conflict",
        info = client(HttpTransportStub()).parseConflictInfo(body.encodeToByteArray()),
    )

    private fun client(transport: HttpTransport, maxRetries: Int = 3) = ApiClient(
        config = DeepIDVConfig(apiKey = "sk_live_super_secret_1234", maxRetries = maxRetries),
        transport = transport,
        sleeper = { slept += it },
        jitter = { 1.0 },
    )

    @Test
    fun `a terminal session reports no current step`() {
        val info = conflict("""{"error":"Session already submitted","current_step":null}""").conflict

        assertEquals(ConflictInfo(currentStep = null), info)
    }

    @Test
    fun `an out of order submission names the step the server expected`() {
        val info = conflict(
            """{"error":"Unexpected step","current_step":1,"step_id":"FACE_LIVENESS"}""",
        ).conflict

        assertEquals(ConflictInfo(currentStep = 1, stepId = "FACE_LIVENESS"), info)
    }

    @Test
    fun `a concurrent duplicate reports the step it collided on`() {
        val info = conflict(
            """{"error":"Step already in progress","current_step":0,"step_id":"ID_VERIFICATION"}""",
        ).conflict

        assertEquals(ConflictInfo(currentStep = 0, stepId = "ID_VERIFICATION"), info)
    }

    @Test
    fun `a retryable not-ready conflict carries the reason to wait on`() {
        val info = conflict(
            """
                {"error":"Result not ready","current_step":1,"step_id":"FACE_LIVENESS",
                 "failure_reason":"FACE_LIVENESS_RESULT_NOT_READY"}
            """.trimIndent(),
        ).conflict

        assertEquals(
            ConflictInfo(
                currentStep = 1,
                stepId = "FACE_LIVENESS",
                failureReason = "FACE_LIVENESS_RESULT_NOT_READY",
            ),
            info,
        )
    }

    @Test
    fun `a 409 that is not json is still reported as a conflict`() = runTest {
        val transport = HttpTransportStub().enqueue(409, "Conflict")

        val error = assertFailsWith<DeepIDVException> { client(transport).get<Unit>("/v1/anything") }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(409, error.status)
        assertNull(error.conflict)
    }

    @Test
    fun `a conflict is never retried, however many retries are configured`() = runTest {
        val transport = HttpTransportStub().apply {
            fallback = {
                HttpResponse(409, emptyMap(), """{"current_step":1}""".encodeToByteArray())
            }
        }

        val error = assertFailsWith<DeepIDVException> { client(transport).get<Unit>("/v1/anything") }

        assertFalse(Retry.isRetryable(error))
        assertEquals(1, transport.callCount)
        assertEquals(emptyList(), slept)
    }

    @Test
    fun `the sdk's terminal-session conflict has no status and an empty info`() {
        val error = DeepIDVException.sessionTerminal()

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals("The session has already finished and cannot be resumed.", error.message)
        assertEquals("conflict_error", error.code)
        assertEquals(ApiErrorCode.SESSION_TERMINAL, error.apiCode)
        assertEquals(ConflictInfo(currentStep = null, stepId = null, failureReason = null), error.conflict)
        assertNull(error.status)
        assertNull(error.rawResponse)
    }
}
