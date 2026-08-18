// testScheduler.currentTime is the only way to assert which timeout actually fired.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.deepidv.internal.http

import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import java.io.IOException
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable

@Serializable
internal data class Echo(val id: String, val count: Int = 0)

class ApiClientTest {

    private val apiKey = "sk_live_super_secret_1234"
    private val slept = mutableListOf<Duration>()

    private fun config(
        timeout: Duration = 30.seconds,
        maxRetries: Int = 3,
        baseUrl: String = "https://api.deepidv.com",
    ) = DeepIDVConfig(
        apiKey = apiKey,
        baseUrl = baseUrl,
        timeout = timeout,
        maxRetries = maxRetries,
        initialRetryDelay = 500.milliseconds,
    )

    private fun apiClient(
        transport: HttpTransport,
        config: DeepIDVConfig = config(),
    ) = ApiClient(
        config = config,
        transport = transport,
        sleeper = { slept += it },
        jitter = { 1.0 },
        now = { Instant.fromEpochMilliseconds(0) },
    )

    // MARK: request construction

    @Test
    fun `a GET carries the auth headers and no content type`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc"}""")

        apiClient(transport).get<Echo>("/v1/echo")

        val request = transport.onlyRequest
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(apiKey, request.headers["x-api-key"])
        assertEquals("application/json", request.headers["Accept"])
        assertFalse(request.headers.containsKey("Content-Type"))
        assertNull(request.body)
    }

    @Test
    fun `a POST sends the encoded body under a json content type`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc"}""")

        apiClient(transport).post<Echo, Echo>("/v1/echo", Echo(id = "sent", count = 2))

        val request = transport.onlyRequest
        assertEquals(HttpMethod.POST, request.method)
        assertEquals("application/json", request.headers["Content-Type"])
        assertEquals("""{"id":"sent","count":2}""", request.body?.decodeToString())
    }

    @Test
    fun `sdk headers win over caller headers`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc"}""")

        apiClient(transport).get<Echo>(
            "/v1/echo",
            RequestOptions(
                headers = mapOf(
                    "x-api-key" to "sk_attacker_key",
                    "X-API-KEY" to "sk_attacker_key_cased",
                    "Accept" to "text/plain",
                    "Idempotency-Key" to "abc-123",
                ),
            ),
        )

        val headers = transport.onlyRequest.headers
        assertEquals(apiKey, headers["x-api-key"])
        assertEquals("application/json", headers["Accept"])
        assertEquals("abc-123", headers["Idempotency-Key"])
        assertFalse(headers.values.contains("sk_attacker_key"))
        assertFalse(headers.values.contains("sk_attacker_key_cased"))
    }

    @Test
    fun `base url and path are joined once`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc"}""")

        apiClient(transport, config(baseUrl = "https://staging.deepidv.com/"))
            .get<Echo>("/v1/echo")

        assertEquals("https://staging.deepidv.com/v1/echo", transport.onlyRequest.url)
    }

    // MARK: success decoding

    @Test
    fun `a 2xx body is decoded`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc","count":7}""")

        val echo = apiClient(transport).get<Echo>("/v1/echo")

        assertEquals(Echo(id = "abc", count = 7), echo)
    }

    @Test
    fun `unknown response fields are ignored`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, """{"id":"abc","count":7,"shipped_later":true}""")

        assertEquals(Echo(id = "abc", count = 7), apiClient(transport).get<Echo>("/v1/echo"))
    }

    @Test
    fun `a Unit caller ignores the body entirely`() = runTest {
        val transport = HttpTransportStub().enqueue(204, "not json at all")

        apiClient(transport).get<Unit>("/v1/echo")

        assertEquals(1, transport.callCount)
    }

    @Test
    fun `an undecodable 2xx is a non-retryable api error`() = runTest {
        val transport = HttpTransportStub()
        repeat(4) { transport.enqueue(200, """{"unexpected":"shape"}""") }

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("Failed to decode response", error.message)
        assertEquals(200, error.status)
        assertEquals(1, transport.callCount)
    }

    // MARK: status mapping

    @Test
    fun `each mapped status becomes its own kind`() = runTest {
        val expected = mapOf(
            400 to DeepIDVException.Kind.VALIDATION,
            401 to DeepIDVException.Kind.AUTHENTICATION,
            402 to DeepIDVException.Kind.INSUFFICIENT_FUNDS,
            403 to DeepIDVException.Kind.AUTHORIZATION,
            404 to DeepIDVException.Kind.NOT_FOUND,
            409 to DeepIDVException.Kind.CONFLICT,
            429 to DeepIDVException.Kind.RATE_LIMIT,
            503 to DeepIDVException.Kind.SERVICE_UNAVAILABLE,
        )

        expected.forEach { (status, kind) ->
            val transport = HttpTransportStub()
            repeat(4) { transport.enqueue(status, """{"message":"nope"}""") }

            val error = assertFailsWith<DeepIDVException> {
                apiClient(transport, config(maxRetries = 0)).get<Echo>("/v1/echo")
            }
            assertEquals(kind, error.kind, "status $status")
            assertEquals(status, error.status, "status $status")
        }
    }

    @Test
    fun `unmapped statuses fall through to the generic api kind`() = runTest {
        listOf(418, 451, 500, 502).forEach { status ->
            val transport = HttpTransportStub()
            repeat(4) { transport.enqueue(status, """{"message":"nope"}""") }

            val error = assertFailsWith<DeepIDVException> {
                apiClient(transport, config(maxRetries = 0)).get<Echo>("/v1/echo")
            }
            assertEquals(DeepIDVException.Kind.API, error.kind, "status $status")
            assertEquals(status, error.status, "status $status")
            assertEquals("api_error", error.code, "status $status")
        }
    }

    @Test
    fun `a 401 names the key only in redacted form`() = runTest {
        val transport = HttpTransportStub().enqueue(401, """{"message":"Invalid API key"}""")

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertTrue(error.message.contains("sk_...1234"))
        assertFalse(error.message.contains(apiKey))
        assertFalse(error.toString().contains(apiKey))
    }

    @Test
    fun `a 429 carries the retry-after the server asked for`() = runTest {
        val transport = HttpTransportStub()
        transport.enqueue(429, """{"message":"slow down"}""", mapOf("Retry-After" to "42"))

        val error = assertFailsWith<DeepIDVException> {
            apiClient(transport, config(maxRetries = 0)).get<Echo>("/v1/echo")
        }

        assertEquals(42.seconds, error.retryAfter)
    }

    @Test
    fun `a 409 body is parsed leniently`() = runTest {
        val transport = HttpTransportStub().enqueue(
            409,
            """{"message":"out of order","current_step":2,"step_id":"id_verification"}""",
        )

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(
            ConflictInfo(currentStep = 2, stepId = "id_verification", failureReason = null),
            error.conflict,
        )
    }

    @Test
    fun `a 409 with a non-json body still reports the conflict`() = runTest {
        val transport = HttpTransportStub().enqueue(409, "Conflict")

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertNull(error.conflict)
        assertEquals("Conflict", error.message)
    }

    @Test
    fun `the raw response is attached with lowercased headers`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(404, """{"message":"gone"}""", mapOf("X-Request-Id" to "req_1"))

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(404, error.rawResponse?.status)
        assertEquals("req_1", error.rawResponse?.headers?.get("x-request-id"))
    }

    // MARK: message extraction

    @Test
    fun `the message field is preferred`() = runTest {
        assertEquals("human readable", messageFor("""{"message":"human readable","error":"raw"}"""))
    }

    @Test
    fun `the error field is the fallback`() = runTest {
        assertEquals("raw code", messageFor("""{"error":"raw code"}"""))
    }

    @Test
    fun `a plain text body is used as-is`() = runTest {
        assertEquals("Insufficient funds", messageFor("  Insufficient funds  "))
    }

    @Test
    fun `a body with neither field falls back to the status`() = runTest {
        assertEquals("HTTP 400", messageFor("""{"detail":"something else"}"""))
        assertEquals("HTTP 400", messageFor(""))
    }

    private suspend fun messageFor(body: String): String {
        val transport = HttpTransportStub().enqueue(400, body)
        return assertFailsWith<DeepIDVException> {
            apiClient(transport).get<Echo>("/v1/echo")
        }.message
    }

    // MARK: transport failures

    @Test
    fun `a transport IOException becomes a network error`() = runTest {
        val transport = HttpTransportStub()
        repeat(4) { transport.enqueueFailure(IOException("connection reset")) }

        val error = assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(DeepIDVException.Kind.NETWORK, error.kind)
        assertTrue(error.message.contains("connection reset"))
        assertEquals(IOException::class, error.cause!!::class)
        assertEquals(4, transport.callCount)
    }

    @Test
    fun `a stalled attempt times out`() = runTest {
        val start = testScheduler.currentTime

        val error = assertFailsWith<DeepIDVException> {
            apiClient(HttpTransport { awaitCancellation() }, config(maxRetries = 0))
                .get<Echo>("/v1/echo")
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertEquals(30_000L, testScheduler.currentTime - start)
    }

    @Test
    fun `an option timeout overrides the configured one`() = runTest {
        val start = testScheduler.currentTime

        assertFailsWith<DeepIDVException> {
            apiClient(HttpTransport { awaitCancellation() }, config(maxRetries = 0))
                .get<Echo>("/v1/echo", RequestOptions(timeout = 2.seconds))
        }

        assertEquals(2_000L, testScheduler.currentTime - start)
    }

    @Test
    fun `cancellation propagates untouched`() = runTest {
        val transport = HttpTransport { throw CancellationException("host cancelled") }

        assertFailsWith<CancellationException> { apiClient(transport).get<Echo>("/v1/echo") }
    }

    // MARK: retry integration

    @Test
    fun `a 503 is retried and then succeeds`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(503, """{"message":"down"}""")
            .enqueue(200, """{"id":"abc"}""")

        val echo = apiClient(transport).get<Echo>("/v1/echo")

        assertEquals("abc", echo.id)
        assertEquals(2, transport.callCount)
        assertEquals(listOf(500.milliseconds), slept)
    }

    @Test
    fun `a 400 is never retried`() = runTest {
        val transport = HttpTransportStub()
        repeat(4) { transport.enqueue(400, """{"message":"bad"}""") }

        assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(1, transport.callCount)
        assertTrue(slept.isEmpty())
    }

    @Test
    fun `the configured retry budget is used when no option is given`() = runTest {
        val transport = HttpTransportStub()
        repeat(6) { transport.enqueue(500, """{"message":"boom"}""") }

        assertFailsWith<DeepIDVException> { apiClient(transport).get<Echo>("/v1/echo") }

        assertEquals(4, transport.callCount)
    }

    @Test
    fun `an option retry budget overrides the configured one`() = runTest {
        val transport = HttpTransportStub()
        repeat(6) { transport.enqueue(500, """{"message":"boom"}""") }

        assertFailsWith<DeepIDVException> {
            apiClient(transport).get<Echo>("/v1/echo", RequestOptions(maxRetries = 1))
        }

        assertEquals(2, transport.callCount)
    }

    @Test
    fun `a zero retry budget sends exactly one request`() = runTest {
        val transport = HttpTransportStub()
        repeat(4) { transport.enqueue(500, """{"message":"boom"}""") }

        assertFailsWith<DeepIDVException> {
            apiClient(transport, config(maxRetries = 0)).get<Echo>("/v1/echo")
        }

        assertEquals(1, transport.callCount)
    }
}
