// testScheduler.currentTime is the only way to assert which timeout actually fired.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.deepidv.classifier

import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.json.DeepIDVJson
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private const val TEST_KEY = "sk_test_detect_0000"
private const val SESSION_ID = "sess-test-1"

private const val ANSWER_BODY = """
    {"present": true, "box": {"xyxy": [10, 20, 300, 200], "score": 0.95},
     "document_type": {"id": "ca_on_dl", "confidence": 0.83, "top3": [["ca_on_dl", 0.83], ["ca_ab_dl", 0.05]]},
     "model_version": "m-test"}
    """

private val request = DetectRequest(
    imageB64 = "aGVsbG8=",
    scanId = "sess-test-1-abc123",
    frame = 7,
    method = "dl",
)

private fun makeClient(transport: HttpTransport): DetectClient {
    val config = DeepIDVConfig(apiKey = TEST_KEY, timeout = 30.seconds, maxRetries = 3)
    val api = ApiClient(config = config, transport = transport, sleeper = {}, jitter = { 1.0 })
    return DetectClient(api = api, sessionId = SESSION_ID)
}

private fun HttpTransportStub.onlyBody(): JsonObject =
    DeepIDVJson.parseToJsonElement(onlyRequest.body!!.decodeToString()).jsonObject

class DetectClientTest {

    // iOS: postsTheFrameToTheSessionRelayWithTheAPIKey
    @Test
    fun `posts the frame to the session relay with the API key`() = runTest {
        val stub = HttpTransportStub().enqueue(200, ANSWER_BODY)
        val result = makeClient(stub).detect(request)

        val sent = stub.onlyRequest
        assertEquals(HttpMethod.POST, sent.method)
        assertTrue(sent.url.endsWith("/v1/sessions/sess-test-1/id-capture/detect"), sent.url)
        assertEquals(TEST_KEY, sent.headers["x-api-key"])
        assertTrue(sent.headers.keys.none { it.equals("Authorization", ignoreCase = true) })

        val json = stub.onlyBody()
        assertEquals(JsonPrimitive("aGVsbG8="), json["image_b64"])
        assertEquals(JsonPrimitive("sess-test-1-abc123"), json["scan_id"])
        assertEquals(JsonPrimitive(7), json["frame"])
        assertEquals(JsonPrimitive("dl"), json["method"])
        assertEquals(4, json.size)

        val answer = (result as? DetectResponse.Answer)?.answer
            ?: error("expected an answer, got $result")
        assertEquals("ca_on_dl", answer.documentType?.id)
        assertEquals("m-test", answer.modelVersion)
        assertEquals(listOf(10.0, 20.0, 300.0, 200.0), answer.box?.xyxy)
        assertEquals(
            listOf(
                DetectAnswer.Candidate("ca_on_dl", 0.83),
                DetectAnswer.Candidate("ca_ab_dl", 0.05),
            ),
            answer.documentType?.top3,
        )
        assertEquals(DetectOutcome.Answer(answer), result.outcome)
    }

    // iOS: aProbeLeavesOutTheFrameNumberAndANoPickLeavesOutTheMethod
    @Test
    fun `a probe leaves out the frame number and a no-pick leaves out the method`() = runTest {
        val stub = HttpTransportStub().enqueue(200, ANSWER_BODY)
        makeClient(stub).detect(DetectRequest(imageB64 = "aGk=", scanId = "scan-abc123"))
        assertEquals(setOf("image_b64", "scan_id"), stub.onlyBody().keys)
    }

    // iOS: neverRetriesAFailedCall
    @Test
    fun `never retries a failed call`() = runTest {
        val stub = HttpTransportStub().apply { fallback = { HttpResponse(status = 503, headers = emptyMap(), body = null) } }
        val result = makeClient(stub).detect(request)
        assertEquals(1, stub.callCount)
        assertEquals(
            DetectResponse.Failure(DetectFailure(503, DetectFailure.Reason.Failed)),
            result,
        )
        assertEquals(DetectOutcome.Failure(503), result.outcome)
    }

    // iOS: aSessionWithoutTheClassifierIsUnavailable
    @Test
    fun `a session without the classifier is unavailable`() = runTest {
        listOf(401, 403, 404, 409).forEach { status ->
            val stub = HttpTransportStub().enqueue(status, """{"message":"no"}""")
            assertEquals(
                DetectResponse.Failure(DetectFailure(status, DetectFailure.Reason.Unavailable)),
                makeClient(stub).detect(request),
                "status $status",
            )
        }
    }

    // iOS: aRateLimitCarriesRetryAfter
    @Test
    fun `a rate limit carries Retry-After`() = runTest {
        val stub = HttpTransportStub().enqueue(429, "", headers = mapOf("Retry-After" to "3"))
        assertEquals(
            DetectResponse.Failure(DetectFailure(429, DetectFailure.Reason.RateLimited(3.seconds))),
            makeClient(stub).detect(request),
        )
    }

    // iOS: otherErrorsCountAsFailures
    @Test
    fun `other errors count as failures`() = runTest {
        listOf(400, 500, 502, 504).forEach { status ->
            val stub = HttpTransportStub().enqueue(status, "")
            assertEquals(
                DetectResponse.Failure(DetectFailure(status, DetectFailure.Reason.Failed)),
                makeClient(stub).detect(request),
                "status $status",
            )
        }
    }

    // iOS: aNetworkErrorIsStatusZero
    @Test
    fun `a network error is status zero`() = runTest {
        val stub = HttpTransportStub().enqueueFailure(IOException("not connected"))
        assertEquals(
            DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed)),
            makeClient(stub).detect(request),
        )
    }

    // iOS: aTimeoutIsStatusZero
    @Test
    fun `a timeout is status zero`() = runTest {
        val start = testScheduler.currentTime
        val result = makeClient(HttpTransport { awaitCancellation() }).detect(request)
        assertEquals(DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed)), result)
        assertEquals(DetectClient.TIMEOUT.inWholeMilliseconds, testScheduler.currentTime - start)
    }

    // iOS: anUndecodableAnswerIsAFailure
    @Test
    fun `an undecodable answer is a failure`() = runTest {
        val stub = HttpTransportStub().enqueue(200, "not json")
        assertEquals(
            DetectResponse.Failure(DetectFailure(200, DetectFailure.Reason.Failed)),
            makeClient(stub).detect(request),
        )
    }

    @Test
    fun `a malformed top3 pair is a failure`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"present": true, "document_type": {"id": null, "top3": [[0.83, "ca_on_dl"]]}}""",
        )
        assertEquals(
            DetectResponse.Failure(DetectFailure(200, DetectFailure.Reason.Failed)),
            makeClient(stub).detect(request),
        )
    }

    @Test
    fun `missing confidence and top3 fall back to their defaults`() = runTest {
        val stub = HttpTransportStub().enqueue(200, """{"present": false, "document_type": {}}""")
        val answer = (makeClient(stub).detect(request) as DetectResponse.Answer).answer
        assertEquals(DetectAnswer.DocumentTypeGuess(id = null, confidence = 0.0), answer.documentType)
        assertNull(answer.top)
    }

    // iOS: cancellationIsThrownNotReported
    @Test
    fun `cancellation is thrown not reported`() = runTest {
        val client = makeClient(HttpTransport { awaitCancellation() })
        var reported: DetectResponse? = null
        val job = launch { reported = client.detect(request) }
        runCurrent()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertNull(reported)
    }

    @Test
    fun `a blank session id fails before any I-O`() {
        val stub = HttpTransportStub()
        val error = assertFailsWith<DeepIDVException> {
            DetectClient(api = ApiClient(DeepIDVConfig(apiKey = TEST_KEY), stub), sessionId = " ")
        }
        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, stub.callCount)
    }

    @Test
    fun `the session id is percent-encoded in the path`() {
        val client = DetectClient(
            api = ApiClient(DeepIDVConfig(apiKey = TEST_KEY), HttpTransportStub()),
            sessionId = "a/b c",
        )
        assertEquals("/v1/sessions/a%2Fb%20c/id-capture/detect", client.path)
    }
}

