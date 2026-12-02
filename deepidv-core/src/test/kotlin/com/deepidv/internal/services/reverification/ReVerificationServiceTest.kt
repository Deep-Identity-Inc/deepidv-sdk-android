// testScheduler.currentTime is the only way to assert which timeout actually fired.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.deepidv.internal.services.reverification

import com.deepidv.ChallengeStep
import com.deepidv.ChallengeType
import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.ReVerifyAttempts
import com.deepidv.ReVerifyDecision
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.TEST_API_KEY
import com.deepidv.internal.services.timingOutTransport
import com.deepidv.internal.upload.LivenessFrameUploader
import com.deepidv.internal.upload.PresignedPutClient
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private const val RE_VERIFICATION_ID = "5f0c6a52-2d0e-4c1b-9b8e-3f7a1d2e4c6b"
private const val CREATE_PATH = "/v1/re-verifications"
private const val LIVENESS_PATH = "/v1/re-verifications/$RE_VERIFICATION_ID/liveness"

private fun TestScope.service(
    transport: HttpTransport,
    timeout: Duration = 30.seconds,
    maxRetries: Int = 3,
): ReVerificationService {
    val config = DeepIDVConfig(apiKey = TEST_API_KEY, timeout = timeout, maxRetries = maxRetries)
    return ReVerificationService(
        api = ApiClient(config = config, transport = transport, sleeper = {}, jitter = { 0.0 }),
        uploader = LivenessFrameUploader(
            putClient = PresignedPutClient(config, transport, sleeper = {}, jitter = { 1.0 }),
            clipScope = backgroundScope,
        ),
    )
}

private val HttpTransportStub.onlyBody: JsonObject
    get() = DeepIDVJson.parseToJsonElement(onlyRequest.body!!.decodeToString()).jsonObject

// Fixtures (§4.6 wire shapes), verbatim from iOS.

private fun createBody(challengeType: ChallengeType): String =
    """
    {"re_verification_id":"$RE_VERIFICATION_ID","workflow_id":"wf-1","status":"PENDING",
     "expires_at":"2026-09-24T12:15:00.000Z",
     "liveness":{"challenge_type":"${challengeType.wireValue}"}}
    """

private const val LIGHT_START_BODY =
    """
    {"liveness_session_id":"lv-1",
     "script":{"challengeType":"FaceMovementAndLightChallenge","durationMs":4000,
               "steps":[{"kind":"move-closer","atMs":0},{"kind":"color","atMs":1500,"color":"#FF0000"}]}}
    """

private const val UPLOAD_URLS_BODY =
    """
    {"frame_upload_urls":["https://s3.test/f0","https://s3.test/f1","https://s3.test/f2"],
     "frame_keys":["k/frame_0.jpg","k/frame_1.jpg","k/frame_2.jpg"],
     "timeline_upload_url":"https://s3.test/t","timeline_key":"k/timeline.json"}
    """

private const val UPLOAD_URLS_WITH_CLIP_BODY =
    """
    {"frame_upload_urls":["https://s3.test/f0","https://s3.test/f1","https://s3.test/f2"],
     "frame_keys":["k/frame_0.jpg","k/frame_1.jpg","k/frame_2.jpg"],
     "timeline_upload_url":"https://s3.test/t","timeline_key":"k/timeline.json",
     "clip_upload_url":"https://s3.test/c","clip_key":"k/clip.mp4"}
    """

private const val VERIFIED_OUTCOME_BODY =
    """
    {"decision":"verified","failed_attempts":0,"max_attempts":3,
     "liveness":{"status":"SUCCEEDED","confidence":91.2},
     "user_id":"user-1","original_session_id":"sess-orig"}
    """

class ReVerificationServiceTest {

    // create

    // iOS: createSendsWorkflowIDAndEmailAndDecodesSession
    @Test
    fun `create sends the workflow id and email and decodes the session`() = runTest {
        for (challengeType in ChallengeType.entries) {
            val stub = HttpTransportStub().enqueue(201, createBody(challengeType))

            val session = service(stub).create(workflowId = "wf-1", email = "bob@x.com")

            assertEquals(RE_VERIFICATION_ID, session.reVerificationId)
            assertEquals("wf-1", session.workflowId)
            assertEquals("PENDING", session.status)
            assertEquals("2026-09-24T12:15:00.000Z", session.expiresAt)
            assertEquals(challengeType, session.livenessChallengeType)

            assertEquals(HttpMethod.POST, stub.onlyRequest.method)
            assertTrue(stub.onlyRequest.url.endsWith(CREATE_PATH), stub.onlyRequest.url)
            // No device_fingerprint.
            assertEquals(setOf("workflow_id", "email"), stub.onlyBody.keys)
            assertEquals("\"wf-1\"", stub.onlyBody["workflow_id"].toString())
            assertEquals("\"bob@x.com\"", stub.onlyBody["email"].toString())
        }
    }

    @Test
    fun `create keeps the configured timeout, with no floor`() = runTest {
        val start = testScheduler.currentTime

        val error = assertFailsWith<DeepIDVException> {
            service(timingOutTransport(CREATE_PATH, HttpTransportStub()), maxRetries = 0)
                .create(workflowId = "wf-1", email = "bob@x.com")
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertEquals(30_000L, testScheduler.currentTime - start)
    }

    // iOS: createStillRetriesOn503
    @Test
    fun `create still retries on 503`() = runTest {
        val stub = HttpTransportStub()
            .enqueue(503, "")
            .enqueue(201, createBody(ChallengeType.FACE_MOVEMENT))

        val session = service(stub, maxRetries = 3).create(workflowId = "wf-1", email = "bob@x.com")

        assertEquals(RE_VERIFICATION_ID, session.reVerificationId)
        assertEquals(2, stub.callCount)
    }

    // startLiveness

    // iOS: startLivenessPostsEmptyBodyAndDecodesLightScript
    @Test
    fun `start liveness posts an empty body and decodes the light script`() = runTest {
        val stub = HttpTransportStub().enqueue(200, LIGHT_START_BODY)

        val session = service(stub).startLiveness(RE_VERIFICATION_ID)

        assertEquals("lv-1", session.livenessSessionId)
        assertEquals(ChallengeType.FACE_MOVEMENT_AND_LIGHT, session.script.challengeType)
        assertEquals(4000, session.script.durationMs)
        assertEquals(
            listOf(ChallengeStep("move-closer", 0), ChallengeStep("color", 1500, "#FF0000")),
            session.script.steps,
        )
        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith("$LIVENESS_PATH/start"), stub.onlyRequest.url)
        assertTrue(stub.onlyBody.isEmpty())
    }

    // iOS: startLivenessWithoutScriptIsDecodeFailure
    @Test
    fun `start liveness without a script is a decode failure`() = runTest {
        val stub = HttpTransportStub().enqueue(200, """{"liveness_session_id":"lv-1"}""")

        val error = assertFailsWith<DeepIDVException> { service(stub).startLiveness(RE_VERIFICATION_ID) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.startsWith("Failed to decode response"), error.message)
    }

    // requestUploadUrls

    // iOS: requestUploadURLsWithoutClipOmitsClipMimeType
    @Test
    fun `request upload urls without a clip omits the clip mime type`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UPLOAD_URLS_BODY)

        val urls = service(stub).requestUploadUrls(RE_VERIFICATION_ID, frameCount = 3)

        assertEquals(3, urls.frameUploadUrls.size)
        assertEquals(listOf("k/frame_0.jpg", "k/frame_1.jpg", "k/frame_2.jpg"), urls.frameKeys)
        assertEquals("https://s3.test/t", urls.timelineUploadUrl)
        assertEquals("k/timeline.json", urls.timelineKey)
        assertNull(urls.clipUploadUrl)
        assertNull(urls.clipKey)

        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith("$LIVENESS_PATH/upload-url"), stub.onlyRequest.url)
        // Absent, never `null`; and no `action`.
        assertEquals(setOf("frame_count"), stub.onlyBody.keys)
        assertEquals("3", stub.onlyBody["frame_count"].toString())
        assertFalse(stub.onlyRequest.body!!.decodeToString().contains("null"))
    }

    // iOS: requestUploadURLsWithClipSendsMimeAndDecodesClipURL
    @Test
    fun `request upload urls with a clip sends the mime and decodes the clip url`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UPLOAD_URLS_WITH_CLIP_BODY)

        val urls = service(stub).requestUploadUrls(
            RE_VERIFICATION_ID,
            frameCount = 8,
            clipMimeType = "video/mp4",
        )

        assertEquals("https://s3.test/c", urls.clipUploadUrl)
        assertEquals("k/clip.mp4", urls.clipKey)
        assertEquals(setOf("frame_count", "clip_mime_type"), stub.onlyBody.keys)
        assertEquals("8", stub.onlyBody["frame_count"].toString())
        assertEquals("\"video/mp4\"", stub.onlyBody["clip_mime_type"].toString())
    }

    // completeLiveness

    // iOS: completeLivenessPostsEmptyBodyAndDecodesOutcome
    @Test
    fun `complete liveness posts an empty body and decodes the outcome`() = runTest {
        val stub = HttpTransportStub().enqueue(200, VERIFIED_OUTCOME_BODY)

        val outcome = service(stub).completeLiveness(RE_VERIFICATION_ID)

        assertEquals(ReVerifyDecision.VERIFIED, outcome.decision)
        assertEquals(ReVerifyAttempts(failed = 0, max = 3), outcome.attempts)
        assertEquals(FaceLivenessResult.Status.SUCCEEDED, outcome.livenessStatus)
        assertEquals(91.2, outcome.livenessConfidence)
        assertEquals("user-1", outcome.userId)
        assertEquals("sess-orig", outcome.originalSessionId)

        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith("$LIVENESS_PATH/complete"), stub.onlyRequest.url)
        assertTrue(stub.onlyBody.isEmpty())
    }

    // iOS: completeLivenessUnknownDecisionIsDecodeFailure
    @Test
    fun `complete liveness with an unknown decision is a decode failure`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"decision":"maybe","failed_attempts":0,"max_attempts":3,"liveness":{"status":"SUCCEEDED","confidence":90}}""",
        )

        val error = assertFailsWith<DeepIDVException> { service(stub).completeLiveness(RE_VERIFICATION_ID) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.startsWith("Failed to decode response"), error.message)
    }

    // iOS: completeLivenessAppliesTimeoutFloor
    @Test
    fun `complete liveness applies the timeout floor`() = runTest {
        for ((configTimeout, expectedMs) in listOf(30.seconds to 60_000L, 90.seconds to 90_000L)) {
            val start = testScheduler.currentTime

            val error = assertFailsWith<DeepIDVException> {
                service(timingOutTransport("$LIVENESS_PATH/complete", HttpTransportStub()), timeout = configTimeout)
                    .completeLiveness(RE_VERIFICATION_ID)
            }

            assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
            assertEquals(expectedMs, testScheduler.currentTime - start, "config timeout $configTimeout")
        }
    }

    // iOS: completeLivenessMakesExactlyOneCall
    @Test
    fun `complete liveness makes exactly one call`() = runTest {
        val cases: List<Pair<String, (HttpTransportStub) -> Unit>> = listOf(
            "503" to { it.enqueue(503, "") },
            "504" to { it.enqueue(504, "") },
            "409" to { it.enqueue(409, """{"error":"liveness_not_started"}""") },
            "io" to { it.enqueueFailure(IOException("connection lost")) },
        )
        for ((name, script) in cases) {
            val stub = HttpTransportStub().also(script)

            val error = assertFailsWith<DeepIDVException>(name) {
                service(stub, maxRetries = 3).completeLiveness(RE_VERIFICATION_ID)
            }

            when (name) {
                "503" -> assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, error.kind)
                "504" -> {
                    assertEquals(DeepIDVException.Kind.API, error.kind)
                    assertEquals(504, error.status)
                }
                "409" -> assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
                "io" -> assertEquals(DeepIDVException.Kind.NETWORK, error.kind)
            }
            assertEquals(1, stub.callCount, name)
        }
    }

    // iOS: completeLivenessTimeoutRaceIsNotRetried
    @Test
    fun `complete liveness timing out is not retried`() = runTest {
        var calls = 0
        val transport = HttpTransport {
            calls++
            awaitCancellation()
        }

        val error = assertFailsWith<DeepIDVException> {
            service(transport, maxRetries = 3).completeLiveness(RE_VERIFICATION_ID)
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertEquals(1, calls)
    }

    @Test
    fun `a blank workflow id or re-verification id is rejected before anything is sent`() = runTest {
        val stub = HttpTransportStub()
        val service = service(stub)

        val errors = listOf(
            assertFailsWith<DeepIDVException> { service.create(workflowId = " ", email = "bob@x.com") },
            assertFailsWith<DeepIDVException> { service.startLiveness("") },
            assertFailsWith<DeepIDVException> { service.requestUploadUrls(" ", frameCount = 3) },
            assertFailsWith<DeepIDVException> { service.completeLiveness("  ") },
        )

        errors.forEach { assertEquals(DeepIDVException.Kind.VALIDATION, it.kind) }
        assertEquals(0, stub.callCount)
    }
}

// Error remap

private enum class Route { CREATE, START, UPLOAD_URL, COMPLETE }

private suspend fun ReVerificationService.call(route: Route) {
    when (route) {
        Route.CREATE -> create(workflowId = "wf-1", email = "bob@x.com")
        Route.START -> startLiveness(RE_VERIFICATION_ID)
        Route.UPLOAD_URL -> requestUploadUrls(RE_VERIFICATION_ID, frameCount = 3)
        Route.COMPLETE -> completeLiveness(RE_VERIFICATION_ID)
    }
}

private data class RemapCase(
    val code: String,
    val status: Int,
    val route: Route,
    val kind: DeepIDVException.Kind,
    val message: String,
)

private const val NOT_FOUND_MESSAGE = "Re-verification isn't available here."
private const val NOT_STARTED_MESSAGE = "No liveness check is in progress. Please start again."
private const val EXPIRED_MESSAGE = "This re-verification has expired. Please start again."
private const val COMPLETED_MESSAGE = "This re-verification has already finished."

private val remapCases = listOf(
    // not_found — every route
    RemapCase("not_found", 404, Route.CREATE, DeepIDVException.Kind.NOT_FOUND, NOT_FOUND_MESSAGE),
    RemapCase("not_found", 404, Route.START, DeepIDVException.Kind.NOT_FOUND, NOT_FOUND_MESSAGE),
    RemapCase("not_found", 404, Route.UPLOAD_URL, DeepIDVException.Kind.NOT_FOUND, NOT_FOUND_MESSAGE),
    RemapCase("not_found", 404, Route.COMPLETE, DeepIDVException.Kind.NOT_FOUND, NOT_FOUND_MESSAGE),
    // reverify_disabled — create
    RemapCase(
        "reverify_disabled", 422, Route.CREATE, DeepIDVException.Kind.API,
        "Re-verification isn't enabled for this workflow.",
    ),
    // user_not_found, not_previously_verified — create
    RemapCase(
        "user_not_found", 422, Route.CREATE, DeepIDVException.Kind.API,
        "No user with this email exists in this organization.",
    ),
    RemapCase(
        "not_previously_verified", 422, Route.CREATE, DeepIDVException.Kind.API,
        "This user hasn't been verified under this workflow yet.",
    ),
    // liveness_not_started — upload-url, complete
    RemapCase("liveness_not_started", 409, Route.UPLOAD_URL, DeepIDVException.Kind.CONFLICT, NOT_STARTED_MESSAGE),
    RemapCase("liveness_not_started", 409, Route.COMPLETE, DeepIDVException.Kind.CONFLICT, NOT_STARTED_MESSAGE),
    // liveness_upload_incomplete — complete
    RemapCase(
        "liveness_upload_incomplete", 409, Route.COMPLETE, DeepIDVException.Kind.CONFLICT,
        "Your capture didn't finish uploading. Please try again.",
    ),
    // expired — start, upload-url, complete
    RemapCase("expired", 409, Route.START, DeepIDVException.Kind.CONFLICT, EXPIRED_MESSAGE),
    RemapCase("expired", 409, Route.UPLOAD_URL, DeepIDVException.Kind.CONFLICT, EXPIRED_MESSAGE),
    RemapCase("expired", 409, Route.COMPLETE, DeepIDVException.Kind.CONFLICT, EXPIRED_MESSAGE),
    // already_completed — start, upload-url, complete
    RemapCase("already_completed", 409, Route.START, DeepIDVException.Kind.CONFLICT, COMPLETED_MESSAGE),
    RemapCase("already_completed", 409, Route.UPLOAD_URL, DeepIDVException.Kind.CONFLICT, COMPLETED_MESSAGE),
    RemapCase("already_completed", 409, Route.COMPLETE, DeepIDVException.Kind.CONFLICT, COMPLETED_MESSAGE),
    // insufficient_balance — complete
    RemapCase(
        "insufficient_balance", 402, Route.COMPLETE, DeepIDVException.Kind.INSUFFICIENT_FUNDS,
        "Re-verification is temporarily unavailable.",
    ),
)

class ReVerificationErrorRemapTest {

    // iOS: serverCodeSurfacesAsTypedError
    @Test
    fun `a server code surfaces as a typed error`() = runTest {
        assertEquals(17, remapCases.size)
        for (case in remapCases) {
            val label = "${case.code} (${case.status}) on ${case.route}"
            val body = """{"error":"${case.code}"}"""
            val stub = HttpTransportStub().enqueue(case.status, body)

            val error = assertFailsWith<DeepIDVException>(label) { service(stub).call(case.route) }

            assertEquals(case.kind, error.kind, label)
            assertEquals(case.status, error.status, label)
            assertEquals(case.code, error.code, label)
            assertEquals(case.message, error.message, label)
            assertEquals(case.status, error.rawResponse?.status, label)
            assertContentEquals(body.encodeToByteArray(), error.rawResponse?.body, label)
            if (case.status == 409) {
                assertEquals(ConflictInfo(failureReason = case.code), error.conflict, label)
            } else {
                assertNull(error.conflict, label)
            }
            // None of the mapped kinds is retryable.
            assertEquals(1, stub.callCount, label)
        }
    }

    // iOS: sandboxForbiddenPassesThroughUnchanged
    @Test
    fun `a sandbox forbidden passes through unchanged`() = runTest {
        val sentence = "Sandbox API keys cannot access this endpoint."
        val stub = HttpTransportStub().enqueue(403, """{"error":"$sentence"}""")

        val error = assertFailsWith<DeepIDVException> { service(stub).call(Route.CREATE) }

        assertEquals(DeepIDVException.Kind.AUTHORIZATION, error.kind)
        assertEquals(403, error.status)
        assertEquals("authorization_error", error.code)
        assertEquals(sentence, error.message)
    }

    // iOS: unknownCodePassesThroughUnchanged
    @Test
    fun `an unknown code passes through unchanged`() = runTest {
        val stub = HttpTransportStub().enqueue(409, """{"error":"some_future_code"}""")

        val error = assertFailsWith<DeepIDVException> { service(stub).call(Route.START) }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals("conflict_error", error.code)
        assertEquals("some_future_code", error.message)
        assertNull(error.conflict)
    }

    // iOS: nonJSONBodyPassesThroughUnchanged
    @Test
    fun `a non-JSON body passes through unchanged`() = runTest {
        val stub = HttpTransportStub().enqueue(409, "upstream conflict")

        val error = assertFailsWith<DeepIDVException> { service(stub).call(Route.COMPLETE) }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(409, error.status)
        assertEquals("conflict_error", error.code)
        assertEquals("upstream conflict", error.message)
        assertNull(error.conflict)
    }

    // iOS: serverErrorSentencePassesThroughUnchanged
    @Test
    fun `a server error sentence passes through unchanged`() = runTest {
        val stub = HttpTransportStub().enqueue(500, """{"error":"Something went wrong."}""")

        val error = assertFailsWith<DeepIDVException> { service(stub).call(Route.COMPLETE) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals(500, error.status)
        assertEquals("api_error", error.code)
        assertEquals("Something went wrong.", error.message)
    }

    // iOS: validationErrorPassesThroughUnchanged
    @Test
    fun `a validation error passes through unchanged`() = runTest {
        val stub = HttpTransportStub().enqueue(
            400,
            """{"message":"Invalid body","hints":[{"path":["frame_count"]}]}""",
        )

        val error = assertFailsWith<DeepIDVException> { service(stub, maxRetries = 0).call(Route.UPLOAD_URL) }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(400, error.status)
        assertEquals("validation_error", error.code)
        assertEquals("Invalid body", error.message)
    }
}
