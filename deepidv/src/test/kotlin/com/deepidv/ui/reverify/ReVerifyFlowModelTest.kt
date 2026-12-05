package com.deepidv.ui.reverify

import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.ReVerifyAttempts
import com.deepidv.ReVerifyDecision
import com.deepidv.ReVerifyOutcome
import com.deepidv.ReVerifyResult
import com.deepidv.ReVerifyResult.FailureReason
import com.deepidv.ReVerifyResult.NotEligibleReason
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.liveness.CaptureResult
import com.deepidv.ui.liveness.TimelineEntry
import com.deepidv.ui.reverify.FakeReVerificationService.CreateCall
import com.deepidv.ui.reverify.FakeReVerificationService.Operation
import com.deepidv.ui.reverify.FakeReVerificationService.UploadUrlCall
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// MARK: - Fixtures (iOS literals)

private val reVerifyCapture = CaptureResult(
    frames = listOf("frame-0", "frame-1", "frame-2").map { it.encodeToByteArray() },
    timeline = listOf(TimelineEntry(index = 0, atMs = 0, kind = "checkpoint", value = "0")),
    clip = "clip".encodeToByteArray(),
)

private val verifiedResult = ReVerifyResult.Verified(
    reVerificationId = "rv-1",
    originalSessionId = "sess-original",
    userId = "user-1",
)

/**
 * A re-verification business-rule error as `ReVerificationService` hands it over
 * (iOS `serverCode`): the server code in `code`. `api` is the only public factory
 * that takes a code, so these carry kind API where iOS has the HTTP-mapped kind;
 * the error rule branches on the code alone for every one of them.
 */
private fun serverCode(code: String, status: Int) =
    DeepIDVException.api("Mapped re-verification copy.", status = status, code = code)

private val livenessNotStarted = serverCode("liveness_not_started", status = 409)
private val uploadIncomplete = serverCode("liveness_upload_incomplete", status = 409)
private val expiredError = serverCode("expired", status = 409)
private val alreadyCompleted = serverCode("already_completed", status = 409)
private val reverifyDisabled = serverCode("reverify_disabled", status = 422)
private val userNotFound = serverCode("user_not_found", status = 422)
private val notPreviouslyVerified = serverCode("not_previously_verified", status = 422)

// Matched on kind, so the factories' own codes stand in for iOS's server codes.
private val insufficientBalance = DeepIDVException.insufficientFunds("Mapped re-verification copy.")

/**
 * On Android [notFoundWithBody] and [notFoundNoBody] coincide: both are
 * `DeepIDVException.notFound` (kind NOT_FOUND, code `not_found_error`), the
 * message aside. iOS tells them apart by code; the rule matches NOT_FOUND on
 * kind, so both ports still hold.
 */
private val notFoundWithBody = DeepIDVException.notFound("Mapped re-verification copy.")

/** A 404 without the re-verification body keeps the HTTP layer's code. */
private val notFoundNoBody = DeepIDVException.notFound("Not Found")
private val sandboxForbidden = DeepIDVException.authorization("Sandbox keys can't use this route.")

/** Message: "Unauthorized (api key: sk_...abcd)", as iOS. */
private val unauthenticated = DeepIDVException.authentication("Unauthorized", apiKey = "sk_test_abcd")
private val invalidBody = DeepIDVException.validation("InvalidBody")
private val serverFailure = DeepIDVException.api("ServerError", status = 500)
private val networkDown = DeepIDVException.network("The Internet connection appears to be offline.")
private val timedOut = DeepIDVException.timeout("Request timed out after 60.0s")

/**
 * The 409 `{"error":"<code>"}` exactly as production hands it to the model: the
 * real `ReVerificationService` (built by [DeepIDVClient]) calls `upload-url` on a
 * loopback server answering 409, and its remap keeps kind CONFLICT with the
 * server code in `code`. Collected outside `runTest`, whose virtual clock would
 * fire the request timeout while real I/O is pending.
 *
 * A short request timeout keeps a server that never answers from stalling the
 * suite. `DeepIDVClient` has no close(), so the server closes the connection
 * after its answer: the client keeps no pooled socket once the call returns.
 */
private fun production409(serverCode: String): DeepIDVException {
    val body = """{"error":"$serverCode"}""".encodeToByteArray()
    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    server.createContext("/") { exchange ->
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.responseHeaders.add("Connection", "close")
        exchange.sendResponseHeaders(409, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    server.start()
    try {
        val client = DeepIDVClient(
            DeepIDVConfig(
                apiKey = "sk_test",
                baseUrl = "http://${server.address.hostString}:${server.address.port}",
                timeout = 5.seconds,
                maxRetries = 0,
            ),
        )
        val error = runBlocking {
            runCatching { client.makeReVerificationService().requestUploadUrls("rv-1", 3, "video/mp4") }
                .exceptionOrNull()
        }
        return assertIs<DeepIDVException>(error)
    } finally {
        server.stop(0)
    }
}

private fun notEligible(reason: NotEligibleReason) =
    Result.success<ReVerifyResult>(ReVerifyResult.Failed(FailureReason.NotEligible(reason)))

/** The service call a test drives the model through (iOS `ReVerifyRoute`). */
private enum class ReVerifyRoute { CREATE, START, UPLOAD_URL, COMPLETE }

/** Makes the [call]-th call of [route]'s operation throw [error]. */
private fun FakeReVerificationService.fail(route: ReVerifyRoute, error: Throwable, call: Int = 1) = fail(
    when (route) {
        ReVerifyRoute.CREATE -> Operation.CREATE
        ReVerifyRoute.START -> Operation.START
        ReVerifyRoute.UPLOAD_URL -> Operation.UPLOAD_URL
        ReVerifyRoute.COMPLETE -> Operation.COMPLETE
    },
    error,
    call,
)

/** A model wired to [fake], with every result and every distinct phase it published. */
private class Harness(
    val model: ReVerifyFlowModel,
    val results: List<Result<ReVerifyResult>>,
    val phases: List<String>,
)

private fun TestScope.harness(
    fake: FakeReVerificationService,
    email: String = "bob@x.com",
    camera: CameraAuthorizer = AlwaysAuthorizedCamera,
    scope: CoroutineScope = this,
): Harness {
    val results = mutableListOf<Result<ReVerifyResult>>()
    val phases = mutableListOf<String>()
    val model = ReVerifyFlowModel(
        workflowId = "wf-1",
        email = email,
        service = fake,
        scope = scope,
        cameraAuthorizer = camera,
        onResult = { results += it },
    )
    // Unconfined, so every phase is seen; StateFlow drops repeats like iOS `removeDuplicates`.
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        model.phase.collect { phases += label(it) }
    }
    return Harness(model, results, phases)
}

private fun label(phase: ReVerifyPhase): String = when (phase) {
    ReVerifyPhase.Checking -> "checking"
    is ReVerifyPhase.Liveness -> "liveness(${phase.session.livenessSessionId})"
    ReVerifyPhase.Uploading -> "uploading"
    ReVerifyPhase.Deciding -> "deciding"
    is ReVerifyPhase.Outcome -> "outcome"
    is ReVerifyPhase.Failed -> "failed(${phase.error.code ?: "-"})"
}

private val Result<ReVerifyResult>.failureKind: DeepIDVException.Kind?
    get() = (exceptionOrNull() as? DeepIDVException)?.kind

// MARK: - Driving helpers

/** The attempt on screen, when the model is capturing. */
private fun currentAttempt(model: ReVerifyFlowModel): ReVerifyPhase.Liveness? =
    model.phase.value as? ReVerifyPhase.Liveness

/** Hands the model a finished capture for the attempt on screen, then waits. */
private fun TestScope.captureCurrentAttempt(model: ReVerifyFlowModel) {
    val attempt = currentAttempt(model) ?: fail("expected Liveness, got ${model.phase.value}")
    model.captured(reVerifyCapture, attempt.session.livenessSessionId)
    advanceUntilIdle()
}

/**
 * Starts the model and, for the routes after `startLiveness`, captures once, so
 * an error injected at [route] is the one the model ends up handling.
 */
private fun TestScope.drive(model: ReVerifyFlowModel, route: ReVerifyRoute) {
    model.start()
    advanceUntilIdle()
    when (route) {
        ReVerifyRoute.CREATE, ReVerifyRoute.START -> Unit
        ReVerifyRoute.UPLOAD_URL, ReVerifyRoute.COMPLETE -> captureCurrentAttempt(model)
    }
}

class ReVerifyFlowModelTest {

    // MARK: Happy path

    // iOS: happyPathRunsCheckingLivenessUploadingDecidingOutcome
    @Test fun `happy path runs checking, liveness, uploading, deciding, outcome`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals(listOf("checking", "liveness(lv-1)", "uploading", "deciding", "outcome"), h.phases)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
        assertEquals(ReVerifyPhase.Outcome(Result.success(verifiedResult)), h.model.phase.value)
        assertEquals(listOf(CreateCall("wf-1", "bob@x.com")), fake.createCalls)
        assertEquals(listOf("rv-1"), fake.startCalls)
        assertEquals(listOf(UploadUrlCall("rv-1", 3, "video/mp4")), fake.uploadUrlCalls)
        assertEquals(listOf("rv-1"), fake.completeCalls)
    }

    // iOS: uploadSendsFramesEncodedTimelineAndClip
    @Test fun `upload sends frames, encoded timeline and clip`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        val upload = assertNotNull(fake.uploadCalls.firstOrNull())
        assertEquals(1, fake.uploadCalls.size)
        assertEquals(reVerifyCapture.frames.size, upload.frames.size)
        reVerifyCapture.frames.zip(upload.frames).forEach { (sent, got) -> assertContentEquals(sent, got) }
        assertEquals(
            """[{"index":0,"atMs":0,"kind":"checkpoint","value":"0"}]""",
            upload.timeline.decodeToString(),
        )
        assertContentEquals(reVerifyCapture.clip, upload.clip)
        assertEquals("https://s3.test/1/frame_0.jpg", upload.urls.frameUploadUrls.firstOrNull())
    }

    // iOS: captureWithoutClipAnnouncesNoClipMime
    @Test fun `capture without clip announces no clip mime`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)
        h.model.start()
        advanceUntilIdle()

        val noClip = CaptureResult(reVerifyCapture.frames, reVerifyCapture.timeline, clip = null)
        h.model.captured(noClip, "lv-1")
        advanceUntilIdle()

        assertNull(fake.uploadUrlCalls.first().clipMimeType)
        assertNull(fake.uploadCalls.first().clip)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: firstAttemptHasNoCountAndNoGuidance
    @Test fun `first attempt has no count and no guidance`() = runTest {
        val h = harness(FakeReVerificationService())
        h.model.start()
        advanceUntilIdle()

        val attempt = currentAttempt(h.model)
        assertEquals("lv-1", attempt?.session?.livenessSessionId)
        assertNull(attempt?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.INITIAL, attempt?.guidance)
    }

    // MARK: Decisions

    // iOS: retryDecisionGoesThroughCheckingToAFreshAttempt
    @Test fun `retry decision goes through checking to a fresh attempt`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        val attempt = currentAttempt(h.model)
        assertEquals("lv-2", attempt?.session?.livenessSessionId)
        assertEquals(2, attempt?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_MISMATCH, attempt?.guidance)
        assertEquals(2, fake.startCalls.size)
        assertEquals(1, fake.createCalls.size)

        captureCurrentAttempt(h.model)

        // Never Deciding straight into Liveness: the new challenge loads under Checking.
        assertEquals(
            listOf(
                "checking", "liveness(lv-1)", "uploading", "deciding",
                "checking", "liveness(lv-2)", "uploading", "deciding", "outcome",
            ),
            h.phases,
        )
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: retryLivenessShowsItsOwnGuidanceAndKeepsTheCount
    @Test fun `retry liveness shows its own guidance and keeps the count`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.outcomes += outcome(ReVerifyDecision.RETRY_LIVENESS, failed = 1)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(2, currentAttempt(h.model)?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_MISMATCH, currentAttempt(h.model)?.guidance)

        captureCurrentAttempt(h.model)
        val attempt = currentAttempt(h.model)
        assertEquals("lv-3", attempt?.session?.livenessSessionId)
        assertEquals(2, attempt?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_LIVENESS, attempt?.guidance)
    }

    // iOS: retryLivenessOnTheFirstAttemptFillsInTheCount
    @Test fun `retry liveness on the first attempt fills in the count`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY_LIVENESS, failed = 0)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals(3, currentAttempt(h.model)?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_LIVENESS, currentAttempt(h.model)?.guidance)
        assertEquals(listOf("deciding", "checking", "liveness(lv-2)"), h.phases.takeLast(3))
    }

    // iOS: strangerCountsDownThenEndsAttemptsExhausted
    @Test fun `stranger counts down then ends attempts exhausted`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 2)
        fake.outcomes += outcome(ReVerifyDecision.FAILED, failed = 3)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(2, currentAttempt(h.model)?.attemptsRemaining)
        captureCurrentAttempt(h.model)
        assertEquals(1, currentAttempt(h.model)?.attemptsRemaining)
        captureCurrentAttempt(h.model)

        assertEquals(
            listOf(Result.success<ReVerifyResult>(ReVerifyResult.Failed(ReVerifyResult.FailureReason.AttemptsExhausted))),
            h.results,
        )
        assertEquals(3, fake.startCalls.size)
        assertFalse(h.model.canRetry)
    }

    // iOS: recognisedButIneligibleOnTheFirstCompleteIsNotReVerified
    @Test fun `recognised but ineligible on the first complete is not re-verified`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.FAILED, failed = 1)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        val notReVerified = Result.success<ReVerifyResult>(
            ReVerifyResult.Failed(ReVerifyResult.FailureReason.NotReVerified),
        )
        assertEquals(listOf(notReVerified), h.results)
        assertEquals(1, fake.startCalls.size)
        assertEquals(ReVerifyPhase.Outcome(notReVerified), h.model.phase.value)
    }

    // iOS: verifiedWithoutIdsIsANonRetryableFailure
    @Test fun `verified without ids is a non-retryable failure`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += ReVerifyOutcome(
            decision = ReVerifyDecision.VERIFIED,
            attempts = ReVerifyAttempts(failed = 0, max = 3),
            livenessStatus = FaceLivenessResult.Status.SUCCEEDED,
            livenessConfidence = 92.0,
            userId = null,
            originalSessionId = "sess-original",
        )
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        val failed = assertIs<ReVerifyPhase.Failed>(h.model.phase.value)
        val error = failed.error
        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertFalse(h.model.canRetry)
        assertTrue(h.results.isEmpty())

        h.model.retry()
        assertEquals(1, fake.completeCalls.size)

        h.model.dismissFailure()
        assertEquals(listOf(Result.failure<ReVerifyResult>(error)), h.results)
    }

    // MARK: Email

    // iOS: blankEmailFailsValidationWithoutCreate (parameterised over "", "   ", "\n")
    @Test fun `blank email fails validation without create`() = runTest {
        for (email in listOf("", "   ", "\n")) {
            val fake = FakeReVerificationService()
            val h = harness(fake, email = email)

            h.model.start()
            advanceUntilIdle()

            val result = assertNotNull(h.results.firstOrNull(), "email=${email.encodeToByteArray().toList()}")
            assertEquals(DeepIDVException.Kind.VALIDATION, result.failureKind)
            assertEquals(1, h.results.size)
            assertTrue(fake.createCalls.isEmpty())
            assertEquals(ReVerifyPhase.Outcome(result), h.model.phase.value)
            assertEquals(listOf("checking", "outcome"), h.phases)

            h.model.cancel()
            h.model.start()
            advanceUntilIdle()
            assertEquals(1, h.results.size)
            assertTrue(fake.createCalls.isEmpty())
        }
    }

    // iOS: createReceivesTheTrimmedEmail
    @Test fun `create receives the trimmed email`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake, email = "  bob@x.com \n")

        drive(h.model, ReVerifyRoute.CREATE)

        assertEquals(listOf(CreateCall("wf-1", "bob@x.com")), fake.createCalls)
    }

    // iOS: callbacksFromAnotherAttemptAreIgnored
    @Test fun `callbacks from another attempt are ignored`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.START)

        h.model.captureFailed(DeepIDVException.captureFailed("stale"), "lv-old")
        h.model.captured(reVerifyCapture, "lv-old")
        advanceUntilIdle()

        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
        assertTrue(fake.uploadUrlCalls.isEmpty())
    }

    // MARK: Cancel and the latch

    // iOS: cancelWhileCheckingDeliversCancelled
    @Test fun `cancel while checking delivers cancelled`() = runTest {
        val fake = FakeReVerificationService()
        fake.hang(Operation.CREATE)
        val h = harness(fake)
        h.model.start()
        advanceUntilIdle()
        assertEquals(1, fake.createCalls.size)

        h.model.cancel()
        advanceUntilIdle()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
        assertTrue(fake.startCalls.isEmpty())
        assertEquals("outcome", h.phases.last())
    }

    // iOS: cancelWhileCapturingDeliversCancelled
    @Test fun `cancel while capturing delivers cancelled`() = runTest {
        val h = harness(FakeReVerificationService())
        drive(h.model, ReVerifyRoute.START)

        h.model.cancel()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
        assertEquals("outcome", h.phases.last())
    }

    // iOS: cancelWhileUploadingDeliversCancelled
    @Test fun `cancel while uploading delivers cancelled`() = runTest {
        val fake = FakeReVerificationService()
        fake.hang(Operation.UPLOAD_URL)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.START)
        h.model.captured(reVerifyCapture, "lv-1")
        advanceUntilIdle()
        assertEquals(1, fake.uploadUrlCalls.size)

        h.model.cancel()
        advanceUntilIdle()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
        assertTrue(fake.uploadCalls.isEmpty())
        assertEquals("outcome", h.phases.last())
    }

    // iOS: cancelWhileDecidingDeliversCancelled
    @Test fun `cancel while deciding delivers cancelled`() = runTest {
        val fake = FakeReVerificationService()
        fake.hang(Operation.COMPLETE)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.START)
        h.model.captured(reVerifyCapture, "lv-1")
        advanceUntilIdle()
        assertEquals(1, fake.completeCalls.size)
        assertEquals(ReVerifyPhase.Deciding, h.model.phase.value)

        h.model.cancel()
        advanceUntilIdle()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
        assertEquals("outcome", h.phases.last())
    }

    // iOS: cancelRightAfterCaptureLeavesTheOutcomeInPlace
    /** A job cancelled before it first ran must not publish a phase over the outcome. */
    @Test fun `cancel right after capture leaves the outcome in place`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.START)

        h.model.captured(reVerifyCapture, "lv-1")
        h.model.cancel()
        advanceUntilIdle()

        val outcome = assertIs<ReVerifyPhase.Outcome>(h.model.phase.value)
        val error = assertIs<DeepIDVException>(outcome.result.exceptionOrNull())
        assertEquals(DeepIDVException.Kind.CANCELLED, error.kind)
        assertEquals("Re-verification was cancelled.", error.message)
        assertTrue(fake.uploadUrlCalls.isEmpty())
        assertEquals(1, h.results.size)
    }

    // iOS: nothingFiresAfterTheOutcome
    @Test fun `nothing fires after the outcome`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)

        h.model.cancel()
        h.model.dismissFailure()
        h.model.retry()
        h.model.start()
        h.model.captured(reVerifyCapture, "lv-1")
        h.model.captureFailed(DeepIDVException.captureFailed("late"), "lv-1")
        advanceUntilIdle()

        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
        assertEquals(ReVerifyPhase.Outcome(Result.success(verifiedResult)), h.model.phase.value)
        assertEquals(1, fake.createCalls.size)
        assertEquals(1, fake.completeCalls.size)
    }

    // MARK: Failed decisions (Task 3 extra: an iOS test neither task listed)

    // iOS: failedDecisionReasonComesFromTheCounters (parameterised)
    /**
     * Accepted boundary: the wire has no reason, so a `failed` that lands on the
     * last budgeted attempt reads as AttemptsExhausted even when the face was
     * recognised.
     */
    @Test fun `failed decision reason comes from the counters`() = runTest {
        val cases = listOf(
            Triple(1, 3, FailureReason.NotReVerified),
            Triple(2, 3, FailureReason.NotReVerified),
            Triple(3, 3, FailureReason.AttemptsExhausted), // recognised-but-ineligible third capture
            Triple(1, 1, FailureReason.AttemptsExhausted), // max_attempts = 1
        )
        for ((failed, max, expected) in cases) {
            val fake = FakeReVerificationService()
            fake.outcomes += outcome(ReVerifyDecision.FAILED, failed = failed, max = max)
            val h = harness(fake)

            drive(h.model, ReVerifyRoute.COMPLETE)

            assertEquals(
                listOf(Result.success<ReVerifyResult>(ReVerifyResult.Failed(expected))),
                h.results,
                "failed=$failed max=$max",
            )
        }
    }

    // MARK: Not eligible

    // iOS: notEligibleOnCreateEndsImmediately (parameterised; Task 3 extra: neither task listed it)
    @Test fun `not eligible on create ends immediately`() = runTest {
        val cases = listOf(
            notFoundWithBody to NotEligibleReason.NOT_FOUND,
            notFoundNoBody to NotEligibleReason.NOT_FOUND,
            reverifyDisabled to NotEligibleReason.DISABLED,
            insufficientBalance to NotEligibleReason.INSUFFICIENT_BALANCE,
            sandboxForbidden to NotEligibleReason.NOT_AUTHORIZED,
            userNotFound to NotEligibleReason.USER_NOT_FOUND,
            notPreviouslyVerified to NotEligibleReason.NOT_PREVIOUSLY_VERIFIED,
        )
        for ((error, reason) in cases) {
            val fake = FakeReVerificationService()
            fake.fail(ReVerifyRoute.CREATE, error)
            val h = harness(fake)

            drive(h.model, ReVerifyRoute.CREATE)

            assertEquals(listOf(notEligible(reason)), h.results, "$error")
            assertEquals(ReVerifyPhase.Outcome(notEligible(reason)), h.model.phase.value)
            // No failure screen in between.
            assertEquals(listOf("checking", "outcome"), h.phases)
            assertFalse(h.model.canRetry)
            assertTrue(fake.startCalls.isEmpty())
        }
    }

    // iOS: createRetrySendsTheSameTrimmedEmail
    @Test fun `create retry sends the same trimmed email`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.CREATE, networkDown)
        val h = harness(fake, email = "  bob@x.com \n")

        drive(h.model, ReVerifyRoute.CREATE)
        h.model.retry()
        advanceUntilIdle()

        assertEquals(listOf("bob@x.com", "bob@x.com"), fake.createCalls.map { it.email })
        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
    }

    // iOS: notFoundWithoutBodyOnAnyRouteIsNotEligible (parameterised)
    @Test fun `not found without body on any route is not eligible`() = runTest {
        for (route in listOf(ReVerifyRoute.START, ReVerifyRoute.UPLOAD_URL, ReVerifyRoute.COMPLETE)) {
            val fake = FakeReVerificationService()
            fake.fail(route, notFoundNoBody)
            val h = harness(fake)

            drive(h.model, route)

            assertEquals(listOf(notEligible(NotEligibleReason.NOT_FOUND)), h.results, "$route")
            assertFalse(h.model.canRetry)
        }
    }

    // iOS: insufficientBalanceOnCompleteIsNotEligibleWithoutReupload
    @Test fun `insufficient balance on complete is not eligible without reupload`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.COMPLETE, insufficientBalance)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals(listOf(notEligible(NotEligibleReason.INSUFFICIENT_BALANCE)), h.results)
        assertEquals(1, fake.uploadCalls.size)
        assertEquals(1, fake.completeCalls.size)
        assertEquals(1, fake.startCalls.size)
    }

    // MARK: Expired

    // iOS: expiredOrAlreadyCompletedEndsExpiredWithoutARecreate (parameterised)
    @Test fun `expired or already completed ends expired without a recreate`() = runTest {
        for (route in listOf(ReVerifyRoute.START, ReVerifyRoute.UPLOAD_URL, ReVerifyRoute.COMPLETE)) {
            for (error in listOf(expiredError, alreadyCompleted)) {
                val fake = FakeReVerificationService()
                fake.fail(route, error)
                val h = harness(fake)

                drive(h.model, route)

                assertEquals(
                    listOf(Result.success<ReVerifyResult>(ReVerifyResult.Failed(FailureReason.Expired))),
                    h.results,
                    "$route ${error.code}",
                )
                assertFalse(h.model.canRetry)
                assertEquals(1, fake.createCalls.size)
            }
        }
    }

    // MARK: Not retryable

    // iOS: unauthenticatedOrInvalidFailsWithCloseOnly (parameterised)
    @Test fun `unauthenticated or invalid fails with close only`() = runTest {
        for (route in ReVerifyRoute.entries) {
            for (error in listOf(unauthenticated, invalidBody)) {
                val fake = FakeReVerificationService()
                fake.fail(route, error)
                val h = harness(fake)

                drive(h.model, route)

                assertEquals(ReVerifyPhase.Failed(error), h.model.phase.value, "$route ${error.kind}")
                assertFalse(h.model.canRetry)
                assertTrue(h.results.isEmpty())

                h.model.dismissFailure()
                // The original error, message included: it's a developer string.
                assertEquals(listOf(Result.failure<ReVerifyResult>(error)), h.results)
            }
        }
    }

    // MARK: Retryable failures and resume points

    // iOS: networkErrorOnCreateRetriesCreate
    @Test fun `network error on create retries create`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.CREATE, networkDown)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.CREATE)
        assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value)
        assertTrue(h.model.canRetry)

        h.model.retry()
        advanceUntilIdle()

        assertEquals(2, fake.createCalls.size)
        assertEquals(1, fake.startCalls.size)
        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
        assertTrue(h.results.isEmpty())
    }

    // iOS: dismissingARetryableFailureDeliversTheOriginalError
    @Test fun `dismissing a retryable failure delivers the original error`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.COMPLETE, serverFailure)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertTrue(h.model.canRetry)

        h.model.dismissFailure()

        assertEquals(listOf(Result.failure<ReVerifyResult>(serverFailure)), h.results)
        assertEquals(ReVerifyPhase.Outcome(Result.failure(serverFailure)), h.model.phase.value)
    }

    // iOS: failedStartLivenessRetriesStartWithTheSameAttemptState
    @Test fun `failed start liveness retries start with the same attempt state`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.fail(ReVerifyRoute.START, networkDown, call = 2)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value)
        assertTrue(h.model.canRetry)

        h.model.retry()
        advanceUntilIdle()

        val attempt = currentAttempt(h.model)
        assertEquals("lv-3", attempt?.session?.livenessSessionId)
        assertEquals(2, attempt?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_MISMATCH, attempt?.guidance)
        assertEquals(1, fake.createCalls.size)
        assertEquals(3, fake.startCalls.size)
    }

    // iOS: deniedCameraFailsAndRetryRechecksThenStarts
    @Test fun `denied camera fails and retry rechecks then starts`() = runTest {
        val fake = FakeReVerificationService()
        val camera = TestCamera(CameraAuthorizationStatus.DENIED)
        val h = harness(fake, camera = camera)

        drive(h.model, ReVerifyRoute.START)
        val failed = assertIs<ReVerifyPhase.Failed>(h.model.phase.value)
        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, failed.error.kind)
        assertEquals("Camera access is required for re-verification.", failed.error.message)
        assertTrue(h.model.canRetry)
        assertTrue(fake.startCalls.isEmpty())

        camera.status = CameraAuthorizationStatus.AUTHORIZED
        h.model.retry()
        advanceUntilIdle()

        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
        assertEquals(1, fake.createCalls.size)
    }

    // iOS: undeterminedCameraAsksAndProceedsWhenGranted
    @Test fun `undetermined camera asks and proceeds when granted`() = runTest {
        val fake = FakeReVerificationService()
        val camera = TestCamera(CameraAuthorizationStatus.NOT_DETERMINED)
        val h = harness(fake, camera = camera)

        drive(h.model, ReVerifyRoute.START)

        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
        assertEquals(1, camera.requestCount)
    }

    // iOS: captureFailureResumesAtANewStartLiveness
    @Test fun `capture failure resumes at a new start liveness`() = runTest {
        val fake = FakeReVerificationService()
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.START)

        val captureError = DeepIDVException.captureFailed("Liveness capture failed")
        h.model.captureFailed(captureError, "lv-1")
        assertEquals(ReVerifyPhase.Failed(captureError), h.model.phase.value)
        assertTrue(h.model.canRetry)

        h.model.retry()
        advanceUntilIdle()

        assertEquals("lv-2", currentAttempt(h.model)?.session?.livenessSessionId)
        assertEquals(2, fake.startCalls.size)
        assertTrue(fake.uploadUrlCalls.isEmpty())
    }

    // iOS: uploadURLFailureKeepsItsErrorAndRetryMintsURLs
    @Test fun `upload URL failure keeps its error and retry mints URLs`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.UPLOAD_URL, timedOut)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.UPLOAD_URL)
        // Kept as TIMEOUT, not rewritten to NETWORK.
        assertEquals(ReVerifyPhase.Failed(timedOut), h.model.phase.value)
        assertTrue(h.model.canRetry)
        assertTrue(fake.uploadCalls.isEmpty())

        h.model.retry()
        advanceUntilIdle()

        assertEquals(2, fake.uploadUrlCalls.size)
        assertEquals(1, fake.uploadCalls.size)
        assertEquals(1, fake.startCalls.size)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: putFailureRetryReuploadsTheSameCaptureToTheSameURLs
    @Test fun `put failure retry reuploads the same capture to the same URLs`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(Operation.UPLOAD, networkDown)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value)
        assertTrue(h.model.canRetry)

        h.model.retry()
        advanceUntilIdle()

        assertEquals(1, fake.uploadUrlCalls.size)
        assertEquals(2, fake.uploadCalls.size)
        val first = fake.uploadCalls.first()
        assertTrue(fake.uploadCalls[1].sameAs(first))
        assertContentEquals(reVerifyCapture.clip, first.clip)
        assertEquals(1, fake.startCalls.size)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: rawTransportErrorFromAPutBecomesNetworkAndResumesTheUpload
    @Test fun `raw transport error from a put becomes network and resumes the upload`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(Operation.UPLOAD, IOException("The network connection was lost."))
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        val failed = assertIs<ReVerifyPhase.Failed>(h.model.phase.value)
        assertEquals(DeepIDVException.Kind.NETWORK, failed.error.kind)
        assertTrue(h.model.canRetry)

        h.model.retry()
        advanceUntilIdle()

        assertEquals(1, fake.uploadUrlCalls.size)
        assertEquals(2, fake.uploadCalls.size)
        assertEquals(fake.uploadCalls[0].urls, fake.uploadCalls[1].urls)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: completeFailureRetriesCompleteOnly (parameterised)
    @Test fun `complete failure retries complete only`() = runTest {
        for (error in listOf(timedOut, networkDown, serverFailure)) {
            val fake = FakeReVerificationService()
            fake.fail(ReVerifyRoute.COMPLETE, error)
            val h = harness(fake)

            drive(h.model, ReVerifyRoute.COMPLETE)
            assertEquals(ReVerifyPhase.Failed(error), h.model.phase.value, "${error.kind}")
            assertTrue(h.model.canRetry)

            h.model.retry()
            advanceUntilIdle()

            assertEquals(2, fake.completeCalls.size)
            assertEquals(1, fake.uploadCalls.size)
            assertEquals(1, fake.uploadUrlCalls.size)
            assertEquals(1, fake.startCalls.size)
            assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
        }
    }

    // MARK: Server recovery codes

    // iOS: uploadIncompleteReuploadsTheSameCaptureAndCompletesAgain
    @Test fun `upload incomplete reuploads the same capture and completes again`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.COMPLETE, uploadIncomplete)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals(1, fake.uploadUrlCalls.size)
        assertEquals(2, fake.uploadCalls.size)
        val first = fake.uploadCalls.first()
        assertTrue(fake.uploadCalls[1].sameAs(first))
        assertEquals(2, fake.completeCalls.size)
        assertEquals(1, fake.startCalls.size)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: notStartedFromCompleteRestartsLivenessWithTheSameAttemptState
    @Test fun `not started from complete restarts liveness with the same attempt state`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 2)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        captureCurrentAttempt(h.model)

        val attempt = currentAttempt(h.model)
        assertEquals("lv-3", attempt?.session?.livenessSessionId)
        assertEquals(2, attempt?.attemptsRemaining)
        assertEquals(ReVerifyGuidance.RETRY_MISMATCH, attempt?.guidance)
        assertEquals(listOf("deciding", "checking", "liveness(lv-3)"), h.phases.takeLast(3))
        assertTrue(h.results.isEmpty())
    }

    // iOS: notStartedFromUploadURLRestartsInsteadOfRetryingUploadURL
    @Test fun `not started from upload URL restarts instead of retrying upload URL`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.UPLOAD_URL, livenessNotStarted)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.UPLOAD_URL)

        assertEquals("lv-2", currentAttempt(h.model)?.session?.livenessSessionId)
        assertEquals(1, fake.uploadUrlCalls.size)
        assertTrue(fake.uploadCalls.isEmpty())

        captureCurrentAttempt(h.model)
        assertEquals(2, fake.uploadUrlCalls.size)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // iOS: secondConsecutiveNotStartedStopsOnTheFailureScreen
    @Test fun `second consecutive not started stops on the failure screen`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 1)
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 2)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals("lv-2", currentAttempt(h.model)?.session?.livenessSessionId)
        captureCurrentAttempt(h.model)

        assertEquals(ReVerifyPhase.Failed(livenessNotStarted), h.model.phase.value)
        assertTrue(h.model.canRetry)
        assertEquals(2, fake.startCalls.size)

        h.model.retry()
        advanceUntilIdle()
        assertEquals("lv-3", currentAttempt(h.model)?.session?.livenessSessionId)
        assertTrue(h.results.isEmpty())
    }

    // iOS: notStartedFromUploadURLAndCompleteCountTogether
    @Test fun `not started from upload URL and complete count together`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.UPLOAD_URL, livenessNotStarted, call = 1)
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 1)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.UPLOAD_URL)
        captureCurrentAttempt(h.model)

        assertEquals(ReVerifyPhase.Failed(livenessNotStarted), h.model.phase.value)
        assertEquals(2, fake.startCalls.size)
    }

    // iOS: aDecisionResetsTheRestartCount
    @Test fun `a decision resets the restart count`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 1)
        fake.fail(ReVerifyRoute.COMPLETE, livenessNotStarted, call = 3)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE) // not started → lv-2
        captureCurrentAttempt(h.model) // retry decision → lv-3
        captureCurrentAttempt(h.model) // not started again, but not in a row → lv-4

        assertEquals("lv-4", currentAttempt(h.model)?.session?.livenessSessionId)
        captureCurrentAttempt(h.model)
        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // MARK: Cancel, retry taps and the latch

    // iOS: cancelOnTheFailureScreenDeliversCancelledNotTheError
    @Test fun `cancel on the failure screen delivers cancelled not the error`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.CREATE, networkDown)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.CREATE)

        h.model.cancel()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
    }

    // iOS: onResultFiresOnceAcrossRetries
    @Test fun `onResult fires once across retries`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        fake.outcomes += outcome(ReVerifyDecision.RETRY_LIVENESS, failed = 1)
        fake.fail(ReVerifyRoute.CREATE, networkDown)
        fake.fail(Operation.UPLOAD, networkDown, call = 2)
        fake.fail(ReVerifyRoute.COMPLETE, timedOut, call = 3)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.CREATE)
        h.model.retry() // create again
        advanceUntilIdle()
        captureCurrentAttempt(h.model) // retry decision
        captureCurrentAttempt(h.model) // PUT fails
        h.model.retry() // re-PUT → retry_liveness decision
        advanceUntilIdle()
        captureCurrentAttempt(h.model) // complete times out
        h.model.retry() // complete again → verified
        advanceUntilIdle()

        assertEquals(listOf(Result.success<ReVerifyResult>(verifiedResult)), h.results)
    }

    // Android-only (Review Focus 3): retry() leaves Failed synchronously, so a
    // second tap before the job runs finds nothing to retry.
    @Test fun `a second retry tap does nothing`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.CREATE, networkDown)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.CREATE)

        h.model.retry()
        assertEquals(ReVerifyPhase.Checking, h.model.phase.value)
        assertFalse(h.model.canRetry)
        h.model.retry()
        advanceUntilIdle()

        assertEquals(2, fake.createCalls.size)
        assertEquals(1, fake.startCalls.size)
        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
    }

    // Android-only (retry sets the phase before launching, as iOS): each resume
    // point shows its own phase the moment "Try again" is tapped.
    @Test fun `retry shows the resumed step's phase synchronously`() = runTest {
        val cases = listOf(
            Triple(ReVerifyRoute.START, Operation.START, ReVerifyPhase.Checking),
            Triple(ReVerifyRoute.COMPLETE, Operation.UPLOAD, ReVerifyPhase.Uploading),
            Triple(ReVerifyRoute.COMPLETE, Operation.COMPLETE, ReVerifyPhase.Deciding),
        )
        for ((route, operation, expected) in cases) {
            val fake = FakeReVerificationService()
            fake.fail(operation, networkDown)
            val h = harness(fake)
            drive(h.model, route)
            assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value, "$operation")

            h.model.retry()

            assertEquals(expected, h.model.phase.value, "$operation")
            advanceUntilIdle()
        }
    }

    // Android-only (Task 2 review carry): on an immediate dispatcher (Main.immediate
    // in production) a failure that relaunches does so inside the failing job's
    // launch; cancel() must still reach the relaunched job, not the finished one.
    @Test fun `a synchronous relaunch is the job cancel stops`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.UPLOAD_URL, livenessNotStarted)
        fake.hang(Operation.START, fromCall = 2)
        val immediate = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val h = harness(fake, scope = immediate)

        h.model.start()
        assertEquals("lv-1", currentAttempt(h.model)?.session?.livenessSessionId)
        // upload-url answers liveness_not_started without suspending: the restart's
        // startLiveness is launched from inside captured()'s own launch and hangs.
        h.model.captured(reVerifyCapture, "lv-1")
        assertEquals(2, fake.startCalls.size)
        assertEquals(ReVerifyPhase.Checking, h.model.phase.value)

        h.model.cancel()
        advanceUntilIdle()

        assertEquals(listOf(Operation.START), fake.cancelledCalls)
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
    }

    // Android-only (Task 3 review carry): the fixtures above carry kind API, but
    // production's 409 keeps kind CONFLICT. The rule must still match the code.
    @Test fun `the production 409 shape of not started restarts liveness`() = runTest {
        val notStarted = production409("liveness_not_started")
        assertEquals(DeepIDVException.Kind.CONFLICT, notStarted.kind)
        assertEquals("liveness_not_started", notStarted.code)
        val fake = FakeReVerificationService()
        fake.fail(ReVerifyRoute.UPLOAD_URL, notStarted)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.UPLOAD_URL)

        assertEquals("lv-2", currentAttempt(h.model)?.session?.livenessSessionId)
        assertTrue(h.results.isEmpty())
    }

    // Android-only (final review I1): a LAZY job keeps its block, and the capture
    // that block captured, until the job itself is dropped, so the model must not
    // hold a job once the run has finished.
    @Test fun `no job is held after the outcome`() = runTest {
        val h = harness(FakeReVerificationService())

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertIs<ReVerifyPhase.Outcome>(h.model.phase.value)
        assertFalse(h.model.hasJobForTest)
    }

    // Android-only (phase 6 parked): a job that ends without finish, here a RETRY
    // decision that goes back to Liveness, drops itself in launch's finally.
    @Test fun `no job is held after a retry decision returns to liveness`() = runTest {
        val fake = FakeReVerificationService()
        fake.outcomes += outcome(ReVerifyDecision.RETRY, failed = 1)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals("lv-2", currentAttempt(h.model)?.session?.livenessSessionId)
        assertTrue(h.results.isEmpty(), "the run has not finished")
        assertFalse(h.model.hasJobForTest)
    }

    // Android-only (phase 6 parked): a failure ends the job without finish too.
    @Test fun `no job is held on the failure screen`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(Operation.UPLOAD, networkDown)
        val h = harness(fake)

        drive(h.model, ReVerifyRoute.COMPLETE)

        assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value)
        assertFalse(h.model.hasJobForTest)
    }

    // Android-only (final review I1).
    @Test fun `no job is held after a failure is dismissed`() = runTest {
        val fake = FakeReVerificationService()
        fake.fail(Operation.UPLOAD, networkDown)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(ReVerifyPhase.Failed(networkDown), h.model.phase.value)

        h.model.dismissFailure()
        advanceUntilIdle()

        assertIs<ReVerifyPhase.Outcome>(h.model.phase.value)
        assertFalse(h.model.hasJobForTest)
    }

    // Android-only (final review I1).
    @Test fun `no job is held after a cancel mid-upload`() = runTest {
        val fake = FakeReVerificationService()
        fake.hang(Operation.UPLOAD)
        val h = harness(fake)
        drive(h.model, ReVerifyRoute.COMPLETE)
        assertEquals(ReVerifyPhase.Uploading, h.model.phase.value)
        assertTrue(h.model.hasJobForTest)

        h.model.cancel()
        advanceUntilIdle()

        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), h.results.map { it.failureKind })
        assertFalse(h.model.hasJobForTest)
    }
}
