package com.deepidv

import com.deepidv.internal.retry.Retry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class DeepIDVExceptionTest {

    @Test
    fun `status factories set kind status and code`() {
        val cases = listOf(
            Triple(
                DeepIDVException.validation("bad", status = 400),
                DeepIDVException.Kind.VALIDATION,
                400 to "validation_error",
            ),
            Triple(
                DeepIDVException.authentication("nope", "sk_live_abcd"),
                DeepIDVException.Kind.AUTHENTICATION,
                401 to "authentication_error",
            ),
            Triple(
                DeepIDVException.insufficientFunds("broke"),
                DeepIDVException.Kind.INSUFFICIENT_FUNDS,
                402 to "insufficient_funds_error",
            ),
            Triple(
                DeepIDVException.authorization("denied"),
                DeepIDVException.Kind.AUTHORIZATION,
                403 to "authorization_error",
            ),
            Triple(
                DeepIDVException.notFound("gone"),
                DeepIDVException.Kind.NOT_FOUND,
                404 to "not_found_error",
            ),
            Triple(
                DeepIDVException.conflict("clash", null),
                DeepIDVException.Kind.CONFLICT,
                409 to "conflict_error",
            ),
            Triple(
                DeepIDVException.rateLimit("slow down"),
                DeepIDVException.Kind.RATE_LIMIT,
                429 to "rate_limit_error",
            ),
            Triple(
                DeepIDVException.serviceUnavailable("down"),
                DeepIDVException.Kind.SERVICE_UNAVAILABLE,
                503 to "service_unavailable_error",
            ),
        )

        cases.forEach { (error, kind, statusAndCode) ->
            val (status, code) = statusAndCode
            assertEquals(kind, error.kind)
            assertEquals(status, error.status)
            assertEquals(code, error.code)
        }
    }

    @Test
    fun `transport factories carry no status`() {
        val network = DeepIDVException.network("offline")
        assertEquals(DeepIDVException.Kind.NETWORK, network.kind)
        assertEquals("network_error", network.code)
        assertNull(network.status)

        val timeout = DeepIDVException.timeout("too slow")
        assertEquals(DeepIDVException.Kind.TIMEOUT, timeout.kind)
        assertEquals("timeout_error", timeout.code)
        assertNull(timeout.status)
    }

    @Test
    fun `local validation carries no status`() {
        val error = DeepIDVException.validation("file is empty")
        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals("validation_error", error.code)
        assertNull(error.status)
    }

    @Test
    fun `api code defaults and can be overridden`() {
        assertEquals("api_error", DeepIDVException.api("boom", status = 418).code)
        assertEquals(
            "upload_url_expired",
            DeepIDVException.api("expired", status = 403, code = "upload_url_expired").code,
        )
        assertEquals(418, DeepIDVException.api("boom", status = 418).status)
    }

    @Test
    fun `capture kinds set their code and are never retryable`() {
        val cameraDenied = DeepIDVException.cameraPermissionDenied("no camera")
        val cancelled = DeepIDVException.cancelled("user quit")
        val captureFailed = DeepIDVException.captureFailed("no frame")

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, cameraDenied.kind)
        assertEquals("camera_permission_denied_error", cameraDenied.code)
        assertEquals(DeepIDVException.Kind.CANCELLED, cancelled.kind)
        assertEquals("cancelled_error", cancelled.code)
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, captureFailed.kind)
        assertEquals("capture_failed_error", captureFailed.code)

        listOf(cameraDenied, cancelled, captureFailed).forEach {
            assertFalse(Retry.isRetryable(it))
        }
    }

    @Test
    fun `the liveness provider kind carries no status and keeps its cause`() {
        val cause = IllegalStateException("socket closed")
        val error = DeepIDVException.faceLivenessProviderError("Session timed out.", cause)

        assertEquals(DeepIDVException.Kind.FACE_LIVENESS_PROVIDER_ERROR, error.kind)
        assertEquals("face_liveness_provider_error", error.code)
        assertEquals("Session timed out.", error.message)
        assertNull(error.status)
        assertEquals(cause, error.cause)
        assertFalse(Retry.isRetryable(error))
    }

    @Test
    fun `the liveness provider kind renders without a status`() {
        val rendered = DeepIDVException.faceLivenessProviderError("Session timed out.").toString()

        assertTrue(rendered.contains("kind=FACE_LIVENESS_PROVIDER_ERROR"))
        assertTrue(rendered.contains("code=face_liveness_provider_error"))
        assertFalse(rendered.contains("status="))
    }

    // iOS: antiCheatBlockedFactoryBuildsTheBlockedKind
    @Test
    fun `the anti-cheat blocked factory builds the blocked kind`() {
        val error = DeepIDVException.antiCheatBlocked("Verification was blocked (verdict: duplicate).")

        assertEquals(DeepIDVException.Kind.ANTI_CHEAT_BLOCKED, error.kind)
        assertEquals("anti_cheat_blocked_error", error.code)
        assertNull(error.status)
        assertTrue(error.message.contains("duplicate"))
    }

    @Test
    fun `retryAfter is carried only by rate limit`() {
        assertEquals(12.seconds, DeepIDVException.rateLimit("slow", 12.seconds).retryAfter)
        assertNull(DeepIDVException.serviceUnavailable("down").retryAfter)
        assertNull(DeepIDVException.api("boom", status = 500).retryAfter)
    }

    @Test
    fun `conflict info is carried only by conflict`() {
        val info = ConflictInfo(currentStep = 2, stepId = "id_verification")
        assertEquals(info, DeepIDVException.conflict("clash", info).conflict)
        assertNull(DeepIDVException.validation("bad").conflict)
    }

    @Test
    fun `redactApiKey shows only the last four characters`() {
        assertEquals("sk_...1234", redactApiKey("sk_live_super_secret_1234"))
        assertEquals("sk_...bcde", redactApiKey("abcde"))
    }

    @Test
    fun `redactApiKey masks keys too short to trim`() {
        assertEquals("****", redactApiKey("abcd"))
        assertEquals("****", redactApiKey("ab"))
        assertEquals("****", redactApiKey(""))
    }

    @Test
    fun `authentication message embeds the redacted key only`() {
        val rawKey = "sk_live_super_secret_1234"
        val error = DeepIDVException.authentication("Invalid API key", rawKey)

        assertFalse(error.message.contains(rawKey))
        assertTrue(error.message.contains("sk_...1234"))
        assertFalse(error.toString().contains(rawKey))
    }

    @Test
    fun `toString renders diagnostics without headers or body`() {
        val raw = RawResponse(
            status = 401,
            headers = mapOf("x-api-key" to "sk_live_super_secret_1234"),
            body = """{"message":"Invalid API key"}""".encodeToByteArray(),
        )
        val error = DeepIDVException.authentication("Invalid API key", "sk_live_super_secret_1234", raw)

        val rendered = error.toString()
        assertTrue(rendered.startsWith("DeepIDVException("))
        assertTrue(rendered.contains("kind=AUTHENTICATION"))
        assertTrue(rendered.contains("code=authentication_error"))
        assertTrue(rendered.contains("status=401"))
        assertFalse(rendered.contains("sk_live_super_secret_1234"))
    }

    @Test
    fun `raw responses compare bodies structurally`() {
        val a = RawResponse(200, mapOf("content-type" to "application/json"), "hi".encodeToByteArray())
        val b = RawResponse(200, mapOf("content-type" to "application/json"), "hi".encodeToByteArray())
        val c = RawResponse(200, mapOf("content-type" to "application/json"), "bye".encodeToByteArray())

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == c)
    }
}
