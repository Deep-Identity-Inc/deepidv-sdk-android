package com.deepidv.ui.reverify

import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.ReVerifyAttempts
import com.deepidv.ReVerifyDecision
import com.deepidv.ReVerifyOutcome
import com.deepidv.ReVerifyResult
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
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
import kotlinx.coroutines.launch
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

/** The service call a test drives the model through (iOS `ReVerifyRoute`). */
private enum class ReVerifyRoute { CREATE, START, UPLOAD_URL, COMPLETE }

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
): Harness {
    val results = mutableListOf<Result<ReVerifyResult>>()
    val phases = mutableListOf<String>()
    val model = ReVerifyFlowModel(
        workflowId = "wf-1",
        email = email,
        service = fake,
        scope = this,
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
}
