package com.deepidv.internal.services.liveness

import com.deepidv.ApiErrorCode
import com.deepidv.ChallengeType
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.testConfig
import com.deepidv.internal.upload.LivenessFrameUploader
import com.deepidv.internal.upload.PresignedPutClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement

private const val STEP_PATH = "/v1/sessions/sess-1/steps/face-liveness"

private fun HttpTransportStub.service(clipScope: CoroutineScope): CustomFaceLivenessService {
    val config = testConfig()
    return CustomFaceLivenessService(
        api = ApiClient(config = config, transport = this),
        uploader = LivenessFrameUploader(
            putClient = PresignedPutClient(config, this, sleeper = {}, jitter = { 1.0 }),
            clipScope = clipScope,
        ),
    )
}

private fun TestScope.serviceOn(stub: HttpTransportStub) = stub.service(backgroundScope)

private fun json(text: String): JsonElement = DeepIDVJson.parseToJsonElement(text)

private val HttpTransportStub.onlyBody: JsonElement
    get() = json(onlyRequest.body!!.decodeToString())

class CustomFaceLivenessServiceTest {

    // iOS: createSessionPostsStartAndDecodesScript
    @Test
    fun `create session posts start and decodes the script`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"liveness":{"liveness_session_id":"lv-1","script":{"challengeType":"FaceMovementChallenge","durationMs":2000,"steps":[{"kind":"move-closer","atMs":0}]}}}""",
        )

        val session = serviceOn(stub).createSession("sess-1")

        assertEquals("lv-1", session.livenessSessionId)
        assertEquals(ChallengeType.FACE_MOVEMENT, session.script.challengeType)
        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith(STEP_PATH), stub.onlyRequest.url)
        assertEquals(json("""{"action":"start"}"""), stub.onlyBody)
    }

    // iOS: createSessionWithoutScriptIsClearValidationError
    @Test
    fun `a start without a script is a clear validation error`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"step_id":"FACE_LIVENESS","step_status":"IN_PROGRESS","liveness":{"liveness_session_id":"lv-1"}}""",
        )

        val error = assertFailsWith<DeepIDVException> { serviceOn(stub).createSession("sess-1") }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertTrue(error.message.contains("no challenge script"), error.message)
    }

    // iOS: fetchResultDecodesServerPassed
    @Test
    fun `fetch result decodes the server's passed`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"liveness":{"status":"SUCCEEDED","confidence":90,"passed":true}}""",
        )

        val result = serviceOn(stub).fetchResult("sess-1")

        assertEquals(FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 90.0, true), result)
        assertTrue(stub.onlyRequest.url.endsWith(STEP_PATH), stub.onlyRequest.url)
        assertEquals(json("""{"action":"complete"}"""), stub.onlyBody)
    }

    // iOS: fetchResultNotLiveIsSuccessWithPassedFalse
    @Test
    fun `a face that is not live is a result with passed false, not an error`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"liveness":{"status":"FAILED","confidence":10,"passed":false}}""",
        )

        val result = serviceOn(stub).fetchResult("sess-1")

        assertEquals(false, result.passed)
        assertEquals(10.0, result.confidence)
    }

    // iOS: requestUploadURLsPostsFrameCount
    @Test
    fun `request upload urls posts the frame count`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"liveness":{"frame_upload_urls":["https://s3/0"],"frame_keys":["k0"],"timeline_upload_url":"https://s3/t","timeline_key":"kt"}}""",
        )

        val urls = serviceOn(stub).requestUploadUrls("sess-1", frameCount = 4)

        assertEquals(listOf("k0"), urls.frameKeys)
        assertTrue(stub.onlyRequest.url.endsWith(STEP_PATH), stub.onlyRequest.url)
        // No clip asked for, so no clip_mime_type key at all: the server schema is strict.
        assertEquals(json("""{"action":"upload-url","frame_count":4}"""), stub.onlyBody)
    }

    @Test
    fun `the clip mime rides along when asked`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"liveness":{"frame_upload_urls":["https://s3/0"],"frame_keys":["k0"],"timeline_upload_url":"https://s3/t","timeline_key":"kt","clip_upload_url":"https://s3/c","clip_key":"kc"}}""",
        )

        val urls = serviceOn(stub).requestUploadUrls("sess-1", frameCount = 4, clipMimeType = "video/mp4")

        assertEquals("https://s3/c", urls.clipUploadUrl)
        assertEquals(
            json("""{"action":"upload-url","frame_count":4,"clip_mime_type":"video/mp4"}"""),
            stub.onlyBody,
        )
    }

    @Test
    fun `a failed attempt without a confidence decodes`() = runTest {
        val stub = HttpTransportStub().enqueue(200, """{"liveness":{"status":"FAILED","passed":false}}""")

        val result = serviceOn(stub).fetchResult("sess-1")

        assertEquals(FaceLivenessResult.Status.FAILED, result.status)
        assertNull(result.confidence)
        assertEquals(false, result.passed)
    }

    @Test
    fun `complete is one call, never a poll`() = runTest {
        val stub = HttpTransportStub().enqueue(
            409,
            """{"code":"LIVENESS_UPLOAD_INCOMPLETE","message":"Frames are missing."}""",
        )

        val error = assertFailsWith<DeepIDVException> { serviceOn(stub).fetchResult("sess-1") }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(ApiErrorCode.LIVENESS_UPLOAD_INCOMPLETE, error.apiCode)
        assertEquals(1, stub.callCount)
    }

    @Test
    fun `a blank session id is rejected before anything is sent`() = runTest {
        val stub = HttpTransportStub()
        val service = serviceOn(stub)

        val errors = listOf(
            assertFailsWith<DeepIDVException> { service.createSession(" ") },
            assertFailsWith<DeepIDVException> { service.requestUploadUrls("", frameCount = 3) },
            assertFailsWith<DeepIDVException> { service.fetchResult(" ") },
        )

        errors.forEach { assertEquals(DeepIDVException.Kind.VALIDATION, it.kind) }
        assertEquals(0, stub.callCount)
    }
}
