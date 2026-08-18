@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.services

import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest

private const val SESSIONS_PATH = "/v1/face/liveness/sessions"

private val sessionBody = """
    {
      "liveness_session_id": "sess-123",
      "region": "us-east-1",
      "credentials": {
        "access_key_id": "ASIA123",
        "secret_access_key": "shh",
        "session_token": "token-abc",
        "expiration": "2026-08-18T12:15:00Z"
      },
      "expires_at": "2026-08-18T12:15:00Z"
    }
""".trimIndent()

private fun resultBody(status: String, confidence: String? = "92.5", passed: Boolean = true): String =
    buildString {
        append("""{"status":"$status"""")
        if (confidence != null) append(""","confidence":$confidence""")
        append(""","passed":$passed}""")
    }

/** Records what the poll loop asked to wait for, without waiting for it. */
private class RecordingSleeper {
    val sleeps = mutableListOf<Duration>()
    val sleep: suspend (Duration) -> Unit = { duration -> sleeps += duration }
}

private fun HttpTransportStub.service(sleeper: RecordingSleeper = RecordingSleeper()) =
    FaceLivenessService(
        api = ApiClient(config = testConfig(), transport = this),
        pollSleeper = sleeper.sleep,
    )

class FaceLivenessServiceTest {

    @Test
    fun `creating a session posts an empty body to the sessions path`() = runTest {
        val transport = HttpTransportStub().enqueue(200, sessionBody)

        transport.service().createSession()

        val request = transport.onlyRequest
        assertEquals(HttpMethod.POST, request.method)
        assertTrue(request.url.endsWith(SESSIONS_PATH), request.url)
        assertTrue(!request.url.contains("?"), request.url)
        assertEquals("{}", request.body?.decodeToString())
    }

    @Test
    fun `the snake case session decodes onto the model`() = runTest {
        val transport = HttpTransportStub().enqueue(200, sessionBody)

        val session = transport.service().createSession()

        assertEquals("sess-123", session.livenessSessionId)
        assertEquals("us-east-1", session.region)
        assertEquals("ASIA123", session.credentials.accessKeyId)
        assertEquals("shh", session.credentials.secretAccessKey)
        assertEquals("token-abc", session.credentials.sessionToken)
        assertEquals("2026-08-18T12:15:00Z", session.credentials.expiration)
        assertEquals("2026-08-18T12:15:00Z", session.expiresAt)
    }

    @Test
    fun `a plain text 402 on create surfaces as insufficient funds`() = runTest {
        val transport = HttpTransportStub().enqueue(402, "Insufficient funds")

        val error = assertFailsWith<DeepIDVException> { transport.service().createSession() }

        assertEquals(DeepIDVException.Kind.INSUFFICIENT_FUNDS, error.kind)
        assertEquals("Insufficient funds", error.message)
    }

    @Test
    fun `api errors on create propagate unchanged`() = runTest {
        val rejected = HttpTransportStub().enqueue(400, """{"message":"bad request"}""")
        val broken = HttpTransportStub().enqueue(500, """{"message":"boom"}""")

        val validation = assertFailsWith<DeepIDVException> { rejected.service().createSession() }
        val api = assertFailsWith<DeepIDVException> { broken.service().createSession() }

        assertEquals(DeepIDVException.Kind.VALIDATION, validation.kind)
        assertEquals(DeepIDVException.Kind.API, api.kind)
        assertEquals(500, api.status)
    }

    @Test
    fun `an overridden threshold rides along as a query parameter`() = runTest {
        val transport = HttpTransportStub().enqueue(200, resultBody("SUCCEEDED"))

        transport.service().fetchResult("sess-123", confidenceThreshold = 90)

        val request = transport.onlyRequest
        assertEquals(HttpMethod.GET, request.method)
        assertTrue(
            request.url.endsWith("$SESSIONS_PATH/sess-123/result?confidence_threshold=90"),
            request.url,
        )
    }

    @Test
    fun `no threshold means no query at all`() = runTest {
        val transport = HttpTransportStub().enqueue(200, resultBody("SUCCEEDED"))

        transport.service().fetchResult("sess-123")

        val url = transport.onlyRequest.url
        assertTrue(url.endsWith("$SESSIONS_PATH/sess-123/result"), url)
        assertTrue(!url.contains("?"), url)
    }

    @Test
    fun `a threshold outside one to a hundred fails before anything is sent`() = runTest {
        listOf(0, 101, -5).forEach { threshold ->
            val transport = HttpTransportStub()

            val error = assertFailsWith<DeepIDVException> {
                transport.service().fetchResult("sess-123", confidenceThreshold = threshold)
            }

            assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
            assertEquals("confidenceThreshold must be between 1 and 100.", error.message)
            assertEquals(0, transport.callCount)
        }
    }

    @Test
    fun `a resolved verdict decodes and is returned straight away`() = runTest {
        val transport = HttpTransportStub().enqueue(200, resultBody("SUCCEEDED"))
        val sleeper = RecordingSleeper()

        val result = transport.service(sleeper).fetchResult("sess-123")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
        assertEquals(92.5, result.confidence)
        assertTrue(result.passed)
        assertEquals(1, transport.callCount)
        assertTrue(sleeper.sleeps.isEmpty())
    }

    @Test
    fun `a check that completed but did not pass is still a verdict`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, resultBody("SUCCEEDED", confidence = "41.0", passed = false))

        val result = transport.service().fetchResult("sess-123")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
        assertEquals(41.0, result.confidence)
        assertTrue(!result.passed)
    }

    @Test
    fun `a failed session returns after one read and is not polled again`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, resultBody("FAILED", confidence = null, passed = false))
        val sleeper = RecordingSleeper()

        val result = transport.service(sleeper).fetchResult("sess-123")

        assertEquals(FaceLivenessResult.Status.FAILED, result.status)
        assertNull(result.confidence)
        assertTrue(!result.passed)
        assertEquals(1, transport.callCount)
        assertTrue(sleeper.sleeps.isEmpty())
    }

    @Test
    fun `an in progress read is polled again after the interval`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, resultBody("IN_PROGRESS", confidence = null, passed = false))
            .enqueue(200, resultBody("SUCCEEDED"))
        val sleeper = RecordingSleeper()

        val result = transport.service(sleeper).fetchResult("sess-123")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
        assertEquals(2, transport.callCount)
        assertEquals(listOf(1.5.seconds), sleeper.sleeps)
    }

    @Test
    fun `a session that never resolves times out inside the cap`() = runTest {
        // Every read says the same thing, which is the shape a stuck session
        // takes: the server reports anything it cannot classify as in progress.
        val stuck = HttpTransportStub().apply {
            fallback = {
                HttpResponse(
                    status = 200,
                    headers = emptyMap(),
                    body = resultBody("IN_PROGRESS", confidence = null, passed = false)
                        .encodeToByteArray(),
                )
            }
        }
        val sleeper = RecordingSleeper()

        val error = assertFailsWith<DeepIDVException> {
            stuck.service(sleeper).fetchResult("sess-123")
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertEquals("Face-liveness result still in progress after 20s", error.message)
        // Thirteen waits of 1.5s fit inside 20s; the fourteenth read is the one
        // that finds no room left for another.
        assertEquals(14, stuck.callCount)
        assertEquals(13, sleeper.sleeps.size)
    }

    @Test
    fun `a status the sdk has never heard of fails the decode`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"status":"PENDING","passed":false}""")

        val error = assertFailsWith<DeepIDVException> { transport.service().fetchResult("sess-123") }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("Failed to decode response", error.message)
    }
}
