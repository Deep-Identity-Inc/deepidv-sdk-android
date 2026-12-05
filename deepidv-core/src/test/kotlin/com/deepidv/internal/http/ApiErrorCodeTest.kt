package com.deepidv.internal.http

import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

/** The server's machine-readable `code`, read off every error body that carries one. */
class ApiErrorCodeTest {

    private fun config(maxRetries: Int) = DeepIDVConfig(
        apiKey = "sk_live_super_secret_1234",
        maxRetries = maxRetries,
    )

    private suspend fun failure(status: Int, body: String): DeepIDVException {
        val client = ApiClient(config(maxRetries = 0), HttpTransportStub().enqueue(status, body))
        return assertFailsWith<DeepIDVException> { client.get<JsonObject>("/v1/test") }
    }

    // iOS: apiCodeIsReadFromTheBodyForEveryStatus
    @Test
    fun `the api code is read from the body for every status`() = runTest {
        val cases = listOf(
            Triple(400, "INVALID_MEDIA", DeepIDVException.Kind.VALIDATION),
            Triple(401, "UNAUTHENTICATED", DeepIDVException.Kind.AUTHENTICATION),
            Triple(402, "INSUFFICIENT_FUNDS", DeepIDVException.Kind.INSUFFICIENT_FUNDS),
            Triple(403, "FORBIDDEN", DeepIDVException.Kind.AUTHORIZATION),
            Triple(404, "SESSION_NOT_FOUND", DeepIDVException.Kind.NOT_FOUND),
            Triple(409, "STEP_OUT_OF_ORDER", DeepIDVException.Kind.CONFLICT),
            Triple(429, "RATE_LIMITED", DeepIDVException.Kind.RATE_LIMIT),
            Triple(500, "INTERNAL_ERROR", DeepIDVException.Kind.API),
            Triple(503, "INTERNAL_ERROR", DeepIDVException.Kind.SERVICE_UNAVAILABLE),
        )
        for ((status, code, kind) in cases) {
            val e = failure(status, """{"error":"Nope","code":"$code"}""")

            assertEquals(kind, e.kind, "status $status")
            assertEquals(ApiErrorCode(code), e.apiCode, "status $status")
        }
    }

    // iOS: jsonPaymentRequiredKeepsItsMessageAndCode
    @Test
    fun `a json 402 keeps its message and code`() = runTest {
        val e = failure(402, """{"error":"Insufficient funds","code":"INSUFFICIENT_FUNDS"}""")

        assertEquals("Insufficient funds", e.message)
        assertEquals(ApiErrorCode.INSUFFICIENT_FUNDS, e.apiCode)
        assertEquals("insufficient_funds_error", e.code)
    }

    // iOS: conflictCarriesCodeAlongsideConflictInfo
    @Test
    fun `a conflict carries the api code alongside its conflict info`() = runTest {
        val e = failure(
            409,
            """
                {"error":"Frames missing","code":"LIVENESS_UPLOAD_INCOMPLETE",
                 "current_step":1,"step_id":"FACE_LIVENESS"}
            """.trimIndent(),
        )

        assertEquals(ApiErrorCode.LIVENESS_UPLOAD_INCOMPLETE, e.apiCode)
        assertEquals(1, e.conflict?.currentStep)
        assertEquals("FACE_LIVENESS", e.conflict?.stepId)
    }

    // iOS: apiCodeIsNilWithoutAStringCodeInAJSONObject
    @Test
    fun `the api code is null without a string code in a json object`() = runTest {
        val cases = listOf(
            402 to "Insufficient funds",
            500 to "<html>Bad Gateway</html>",
            404 to """{"error":"Session not found"}""",
            400 to """{"error":"Bad","code":42}""",
            400 to """["code","VALIDATION_ERROR"]""",
        )
        for ((status, body) in cases) {
            assertNull(failure(status, body).apiCode, body)
        }
    }

    // iOS: sdkOriginatedErrorsHaveNoAPICode
    @Test
    fun `sdk-originated errors have no api code`() {
        val errors = listOf(
            DeepIDVException.network("offline"),
            DeepIDVException.timeout("slow"),
            DeepIDVException.cancelled("backed out"),
            DeepIDVException.captureFailed("no frame"),
            DeepIDVException.validation("bad input"),
        )
        for (e in errors) assertNull(e.apiCode, e.toString())
    }

    // iOS: apiCodeIsPartOfEqualityAndDescription
    @Test
    fun `the api code is part of the description`() {
        val withCode = DeepIDVException.conflict("Conflict", apiCode = ApiErrorCode.STEP_CONFLICT)

        assertTrue(withCode.toString().contains("apiCode=STEP_CONFLICT"))
        assertFalse(DeepIDVException.conflict("Conflict").toString().contains("apiCode"))
    }
}
