package com.deepidv.internal.services.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.IPCheckResult
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.testConfig
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private const val UNIQUE_BODY = """{"verdict":"UNIQUE","action":"allow"}"""
private const val CLEAR_BODY = """{"verdict":"CLEAR","action":"allow","evidence":{}}"""
private val imageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

private fun HttpTransportStub.service(
    codec: AntiCheatImageCodec = FakeAntiCheatImageCodec(longest = null),
    workDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
): IGamingService = IGamingService(
    api = ApiClient(config = testConfig(), transport = this),
    codec = codec,
    workDispatcher = workDispatcher,
)

/** Runs each dispatched block inline, flagging the thread while it does. */
private class RecordingDispatcher : CoroutineDispatcher() {
    private val running = ThreadLocal<Boolean>()
    var dispatches = 0
        private set

    val isRunningOnIt: Boolean get() = running.get() == true

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatches++
        running.set(true)
        try {
            block.run()
        } finally {
            running.set(false)
        }
    }
}

private val HttpTransportStub.onlyBody: JsonObject
    get() = DeepIDVJson.parseToJsonElement(onlyRequest.body!!.decodeToString()).jsonObject

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.content

class IGamingServiceTest {

    // iOS: antiCheatPostsBase64ImageWithSnakeCaseFields
    @Test
    fun `anti-cheat posts the base64 image with snake_case fields`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)

        val result = stub.service().checkAntiCheat(
            sessionId = "sess-1",
            image = FileInput.Bytes(imageBytes),
            deviceFingerprint = "fp-9",
        )

        assertEquals(AntiCheatResult.Verdict.Unique, result.verdict)
        assertEquals(AntiCheatResult.Action.Allow, result.action)
        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith("/v1/igaming/anti-cheat"), stub.onlyRequest.url)
        val body = stub.onlyBody
        assertEquals("sess-1", body.string("session_id"))
        assertEquals("fp-9", body.string("device_fingerprint"))
        // Raw base64 of the bytes, with no `data:image/...;base64,` prefix.
        assertEquals(Base64.Default.encode(imageBytes), body.string("image"))
    }

    // iOS: antiCheatOmitsNilDeviceFingerprint
    @Test
    fun `anti-cheat omits a null device fingerprint`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)

        stub.service().checkAntiCheat(sessionId = "sess-1", image = FileInput.Bytes(imageBytes), deviceFingerprint = null)

        assertFalse("device_fingerprint" in stub.onlyBody)
    }

    // iOS: antiCheatRejectsOversizedImageBeforeAnyNetworkIO
    @Test
    fun `anti-cheat rejects an oversized non-image before any network I-O`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)
        // ~4.5 MB of raw bytes is ~6 MB of base64, over the 5 MB JSON body cap.
        val oversized = ByteArray(4_500_000)

        val error = assertFailsWith<DeepIDVException> {
            stub.service(FakeAntiCheatImageCodec(longest = null))
                .checkAntiCheat(sessionId = "sess-1", image = FileInput.Bytes(oversized), deviceFingerprint = null)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, stub.callCount)
    }

    // iOS: antiCheatMapsSessionNotFoundTo404NotFound
    @Test
    fun `anti-cheat maps a missing session to NOT_FOUND`() = runTest {
        val stub = HttpTransportStub().enqueue(404, """{"error":"Session not found"}""")

        val error = assertFailsWith<DeepIDVException> {
            stub.service().checkAntiCheat(sessionId = "missing", image = FileInput.Bytes(imageBytes), deviceFingerprint = null)
        }

        assertEquals(DeepIDVException.Kind.NOT_FOUND, error.kind)
        assertEquals("Session not found", error.message)
    }

    // iOS: antiCheatDecodesFailSoftUnavailableAsSuccess
    @Test
    fun `anti-cheat decodes the fail-soft unavailable answer as a success`() = runTest {
        val stub = HttpTransportStub().enqueue(200, """{"verdict":"UNAVAILABLE","action":"allow"}""")

        val result = stub.service().checkAntiCheat(
            sessionId = "sess-1",
            image = FileInput.Bytes(imageBytes),
            deviceFingerprint = null,
        )

        assertEquals(AntiCheatResult.Verdict.Unavailable, result.verdict)
        assertFalse(result.isBlocked)
    }

    // iOS: vpnCheckPostsSessionAndIPToVPNDetection
    @Test
    fun `the vpn check posts the session and ip to vpn-detection`() = runTest {
        val stub = HttpTransportStub().enqueue(200, CLEAR_BODY)

        val result = stub.service().checkVPN(sessionId = "sess-1", ipAddress = "203.0.113.7")

        assertEquals(IPCheckResult.Verdict.Clear, result.verdict)
        assertEquals(HttpMethod.POST, stub.onlyRequest.method)
        assertTrue(stub.onlyRequest.url.endsWith("/v1/igaming/vpn-detection"), stub.onlyRequest.url)
        assertEquals("sess-1", stub.onlyBody.string("session_id"))
        assertEquals("203.0.113.7", stub.onlyBody.string("ip_address"))
    }

    // iOS: jurisdictionCheckPostsToIPJurisdiction
    @Test
    fun `the jurisdiction check posts to ip-jurisdiction`() = runTest {
        val stub = HttpTransportStub().enqueue(
            200,
            """{"verdict":"HIT","action":"block","evidence":{"country":"US","state":"UT"}}""",
        )

        val result = stub.service().checkIPJurisdiction(sessionId = "sess-1", ipAddress = "203.0.113.7")

        assertEquals(IPCheckResult.Verdict.Hit, result.verdict)
        assertEquals("block", result.action)
        assertEquals(mapOf("country" to "US", "state" to "UT"), result.evidence)
        assertTrue(stub.onlyRequest.url.endsWith("/v1/igaming/ip-jurisdiction"), stub.onlyRequest.url)
        assertEquals("sess-1", stub.onlyBody.string("session_id"))
        assertEquals("203.0.113.7", stub.onlyBody.string("ip_address"))
    }

    // iOS: antiCheatBodyNeverEscapesBase64Slashes
    @Test
    fun `the anti-cheat body never escapes base64 slashes`() = runTest {
        // 0xFF 0xFF 0xFF encodes to "////". An escaped "\/" would inflate a
        // near-cap payload past the server's 5 MB body limit.
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)

        stub.service().checkAntiCheat(
            sessionId = "sess-1",
            image = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())),
            deviceFingerprint = null,
        )

        val text = stub.onlyRequest.body!!.decodeToString()
        assertTrue(text.contains("////"), text)
        assertFalse(text.contains("\\/"), text)
    }

    @Test
    fun `a workflow without the anti-cheat step surfaces STEP_NOT_CONFIGURED as a conflict`() = runTest {
        val stub = HttpTransportStub().enqueue(
            409,
            """{"code":"STEP_NOT_CONFIGURED","error":"Workflow has no anti-cheat step"}""",
        )

        val error = assertFailsWith<DeepIDVException> {
            stub.service().checkAntiCheat(
                sessionId = "sess-1",
                image = FileInput.Bytes(imageBytes),
                deviceFingerprint = null,
            )
        }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(ApiErrorCode.STEP_NOT_CONFIGURED, error.apiCode)
    }

    @Test
    fun `a workflow without the ip step surfaces STEP_NOT_CONFIGURED as a conflict`() = runTest {
        val stub = HttpTransportStub().enqueue(
            409,
            """{"code":"STEP_NOT_CONFIGURED","error":"Workflow has no vpn-detection step"}""",
        )

        val error = assertFailsWith<DeepIDVException> {
            stub.service().checkVPN(sessionId = "sess-1", ipAddress = "203.0.113.7")
        }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(ApiErrorCode.STEP_NOT_CONFIGURED, error.apiCode)
    }

    @Test
    fun `an image over the presign cap still reaches the normalizer`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)
        val codec = FakeAntiCheatImageCodec(longest = 4000)

        val result = stub.service(codec).checkAntiCheat(
            sessionId = "sess-1",
            image = FileInput.Bytes(ByteArray(16 * 1024 * 1024)),
            deviceFingerprint = null,
        )

        assertEquals(AntiCheatResult.Verdict.Unique, result.verdict)
        assertEquals(1, codec.longestSideCalls)
        assertEquals(listOf(AntiCheatImageNormalizer.FIRST_RUNG_CEILING), codec.rungs)
        assertEquals(Base64.Default.encode(ByteArray(2048 * 10)), stub.onlyBody.string("image"))
    }

    @Test
    fun `a blank session id fails validation before any I-O`() = runTest {
        val stub = HttpTransportStub()
        val service = stub.service()

        listOf<suspend () -> Unit>(
            { service.checkAntiCheat(" ", FileInput.Bytes(imageBytes), null) },
            { service.checkVPN("", "203.0.113.7") },
            { service.checkIPJurisdiction("  ", "203.0.113.7") },
        ).forEach { call ->
            val error = assertFailsWith<DeepIDVException> { call() }
            assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        }
        assertEquals(0, stub.callCount)
    }

    @Test
    fun `the image work runs on the injected dispatcher, not the caller's`() = runTest {
        val stub = HttpTransportStub().enqueue(200, UNIQUE_BODY)
        val dispatcher = RecordingDispatcher()
        var codecRanOnDispatcher: Boolean? = null
        val codec = FakeAntiCheatImageCodec(longest = 800) {
            codecRanOnDispatcher = dispatcher.isRunningOnIt
        }

        stub.service(codec, workDispatcher = dispatcher).checkAntiCheat(
            sessionId = "sess-1",
            image = FileInput.Bytes(ByteArray(4_500_000)),
            deviceFingerprint = null,
        )

        assertEquals(true, codecRanOnDispatcher)
        assertTrue(dispatcher.dispatches > 0)
        assertEquals(1, stub.callCount)
    }

    @Test
    fun `an anti-cheat answer missing a required field fails as an API error`() = runTest {
        listOf("""{"action":"allow"}""", """{"verdict":"UNIQUE"}""").forEach { body ->
            val stub = HttpTransportStub().enqueue(200, body)

            val error = assertFailsWith<DeepIDVException> {
                stub.service().checkAntiCheat(
                    sessionId = "sess-1",
                    image = FileInput.Bytes(imageBytes),
                    deviceFingerprint = null,
                )
            }

            assertEquals(DeepIDVException.Kind.API, error.kind, body)
        }
    }
}
