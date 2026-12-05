package com.deepidv.ui.liveness

import com.deepidv.ChallengeType
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.ui.capture.FakeCameraAuthorizer
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private class Reports {
    val all = mutableListOf<Result<FaceLivenessResult>>()
    val record: (Result<FaceLivenessResult>) -> Unit = { all += it }

    fun kinds(): List<DeepIDVException.Kind?> = all.map { (it.exceptionOrNull() as? DeepIDVException)?.kind }
}

/** A prompt that blows up instead of answering. */
private object ThrowingCameraAuthorizer : CameraAuthorizer {
    override fun status() = CameraAuthorizationStatus.NOT_DETERMINED
    override suspend fun request(): Boolean = throw IllegalStateException("no launcher")
}

class CustomFaceLivenessModelTest {

    private val frame = byteArrayOf(1)
    private val timeline = "[]".encodeToByteArray()

    private fun TestScope.model(
        service: StubCustomFaceLivenessService,
        reports: Reports,
        authorizer: CameraAuthorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.AUTHORIZED),
    ) = CustomFaceLivenessModel(service, "sess-1", this, authorizer, reports.record)

    /** Starts and runs to `Capturing`. */
    private fun TestScope.capturing(
        service: StubCustomFaceLivenessService,
        reports: Reports,
    ): CustomFaceLivenessModel = model(service, reports).also {
        it.start()
        advanceUntilIdle()
        assertIs<CustomFaceLivenessModel.State.Capturing>(it.state.value)
    }

    // iOS: startCreatesAndPublishesScript
    @Test fun `start creates a session and publishes its script`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val model = model(service, Reports())
        model.start()
        assertEquals(CustomFaceLivenessModel.State.Creating, model.state.value)
        advanceUntilIdle()
        val state = assertIs<CustomFaceLivenessModel.State.Capturing>(model.state.value)
        assertEquals(ChallengeType.FACE_MOVEMENT, state.session.script.challengeType)
        assertEquals("lv-1", state.session.livenessSessionId)
    }

    // iOS: submitUploadsFetchesAndEmitsPassedOnce
    @Test fun `submit uploads, fetches and reports a pass once`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        assertEquals(CustomFaceLivenessModel.State.Uploading, model.state.value)
        advanceUntilIdle()
        assertEquals(1, reports.all.size)
        assertEquals(true, reports.all.single().getOrNull()?.passed)
        assertIs<CustomFaceLivenessModel.State.Finished>(model.state.value)
        assertEquals(1, service.requestedFrameCount)
        val uploaded = assertNotNull(service.uploaded)
        assertContentEquals(frame, uploaded.first.single())
        assertContentEquals(timeline, uploaded.second)
        assertEquals(1, service.fetchCount)
    }

    @Test fun `the upload is followed by fetching the verdict`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { fetchGate = gate }
        val model = capturing(service, Reports())
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessModel.State.Fetching, model.state.value)
        gate.complete(Unit)
    }

    // iOS: cancelEmitsCancelledOnce
    @Test fun `cancel reports cancelled once`() = runTest {
        val reports = Reports()
        val model = capturing(StubCustomFaceLivenessService(movementScript), reports)
        model.cancel()
        model.cancel()
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), reports.kinds())
    }

    @Test fun `back mid-attempt leaves a cancelled state with no try again and hands back to the host`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val model = capturing(service, reports)
        assertTrue(model.state.value.ownsBack)
        model.cancel()
        assertEquals(CustomFaceLivenessModel.State.Cancelled, model.state.value)
        // The next back reaches the host.
        assertFalse(model.state.value.ownsBack)
        // Nothing can start another attempt after CANCELLED.
        model.retry()
        model.start()
        model.cancel()
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessModel.State.Cancelled, model.state.value)
        assertEquals(1, service.createCount)
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), reports.kinds())
    }

    @Test fun `cancel after a result is a no-op and keeps the result screen`() = runTest {
        val reports = Reports()
        val model = capturing(StubCustomFaceLivenessService(movementScript), reports)
        model.captureFailed(DeepIDVException.captureFailed("timed out"))
        model.cancel()
        assertIs<CustomFaceLivenessModel.State.Failed>(model.state.value)
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAPTURE_FAILED), reports.kinds())
    }

    @Test fun `a submit with no frames is a capture failure and never asks for upload urls`() = runTest {
        // iOS: no equivalent (Android Decision 6b, defence in depth behind the controller's NO_FRAMES)
        val service = StubCustomFaceLivenessService(lightScript)
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(emptyList(), timeline, byteArrayOf(9))
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAPTURE_FAILED), reports.kinds())
        val state = assertIs<CustomFaceLivenessModel.State.Failed>(model.state.value)
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, state.error.kind)
        assertNull(service.requestedFrameCount)
        assertNull(service.uploaded)
        // Still retryable.
        model.retry()
        advanceUntilIdle()
        assertIs<CustomFaceLivenessModel.State.Capturing>(model.state.value)
    }

    @Test fun `a clip is announced as mp4`() = runTest {
        val service = StubCustomFaceLivenessService(lightScript)
        val model = capturing(service, Reports())
        val clip = byteArrayOf(9, 9)
        model.submit(listOf(frame, frame), timeline, clip)
        advanceUntilIdle()
        assertEquals("video/mp4", service.requestedClipMime)
        assertContentEquals(clip, assertNotNull(service.uploaded).third)
    }

    @Test fun `an attempt without a clip asks for no clip upload`() = runTest {
        val service = StubCustomFaceLivenessService(lightScript)
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertNull(service.requestedClipMime)
        assertNull(assertNotNull(service.uploaded).third)
        assertTrue(reports.all.single().isSuccess)
    }

    @Test fun `try again starts a fresh session`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val model = capturing(service, Reports())
        model.captureFailed(DeepIDVException.captureFailed("timed out"))
        assertIs<CustomFaceLivenessModel.State.Failed>(model.state.value)
        model.retry()
        advanceUntilIdle()
        assertEquals(2, service.createCount)
        val state = assertIs<CustomFaceLivenessModel.State.Capturing>(model.state.value)
        assertEquals("lv-2", state.session.livenessSessionId)
    }

    @Test fun `each attempt reports once`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val model = capturing(service, reports)
        model.captureFailed(DeepIDVException.captureFailed("timed out"))
        model.captureFailed(DeepIDVException.captureFailed("timed out again"))
        model.retry()
        advanceUntilIdle()
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.cancel()
        assertEquals(2, reports.all.size)
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, reports.kinds()[0])
        assertTrue(reports.all[1].isSuccess)
    }

    @Test fun `a result in flight when cancelled is never reported`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { fetchGate = gate }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), reports.kinds())
        assertEquals(CustomFaceLivenessModel.State.Cancelled, model.state.value)
    }

    @Test fun `cancel while the session is being created reports once and never captures`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { createGate = gate }
        val reports = Reports()
        val model = model(service, reports)
        model.start()
        advanceUntilIdle()
        model.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), reports.kinds())
        assertEquals(CustomFaceLivenessModel.State.Cancelled, model.state.value)
    }

    @Test fun `cancel during the upload reports once and never fetches`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { uploadGate = gate }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CANCELLED), reports.kinds())
        assertEquals(0, service.fetchCount)
    }

    @Test fun `try again while a verdict is in flight drops the old verdict`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { fetchGate = gate }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.retry()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(reports.all.isEmpty())
        val state = assertIs<CustomFaceLivenessModel.State.Capturing>(model.state.value)
        assertEquals("lv-2", state.session.livenessSessionId)
    }

    @Test fun `a refused camera reports once even if the person then backs out`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val model = model(service, reports, FakeCameraAuthorizer(CameraAuthorizationStatus.DENIED))
        model.begin()
        advanceUntilIdle()
        model.cancel()
        model.retry()
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED), reports.kinds())
        assertEquals(CustomFaceLivenessModel.State.PermissionDenied, model.state.value)
        assertEquals(0, service.createCount)
    }

    @Test fun `a prompt that is declined is a refusal`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.NOT_DETERMINED, grantOnRequest = false)
        val model = model(service, reports, authorizer)
        model.begin()
        advanceUntilIdle()
        assertEquals(1, authorizer.requestCount)
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED), reports.kinds())
        assertEquals(0, service.createCount)
    }

    @Test fun `a prompt that fails is a refusal`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val reports = Reports()
        val model = model(service, reports, ThrowingCameraAuthorizer)
        model.begin()
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED), reports.kinds())
        assertEquals(CustomFaceLivenessModel.State.PermissionDenied, model.state.value)
    }

    @Test fun `a granted prompt starts the check, and begin runs only once`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.NOT_DETERMINED, grantOnRequest = true)
        val model = model(service, Reports(), authorizer)
        model.begin()
        advanceUntilIdle()
        model.begin()
        advanceUntilIdle()
        assertEquals(1, authorizer.requestCount)
        assertEquals(1, service.createCount)
        assertIs<CustomFaceLivenessModel.State.Capturing>(model.state.value)
    }

    @Test fun `a capture failure outside capturing is ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { fetchGate = gate }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.captureFailed(DeepIDVException.captureFailed("late"))
        assertEquals(CustomFaceLivenessModel.State.Fetching, model.state.value)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(reports.all.single().isSuccess)
    }

    @Test fun `a capture with no frames is reported as the capture failure it is`() = runTest {
        val reports = Reports()
        val service = StubCustomFaceLivenessService(lightScript)
        val model = capturing(service, reports)
        model.captureFailed(DeepIDVException.captureFailed("No frames were captured."))
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.CAPTURE_FAILED), reports.kinds())
        assertNull(service.requestedFrameCount)
    }

    @Test fun `a submit outside capturing is ignored`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript)
        val model = model(service, Reports())
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessModel.State.Idle, model.state.value)
        assertNull(service.requestedFrameCount)
    }

    @Test fun `a failed create is reported as its error`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript).apply {
            createError = DeepIDVException.network("offline")
        }
        val reports = Reports()
        val model = model(service, reports)
        model.start()
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.NETWORK), reports.kinds())
        assertIs<CustomFaceLivenessModel.State.Failed>(model.state.value)
    }

    @Test fun `a foreign error is reported as a network failure`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript).apply { uploadError = IllegalStateException() }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.NETWORK), reports.kinds())
        assertIs<IllegalStateException>(reports.all.single().exceptionOrNull()?.cause)
    }

    @Test fun `a failed verdict is reported as its error`() = runTest {
        val service = StubCustomFaceLivenessService(movementScript).apply {
            fetchError = DeepIDVException.network("offline")
        }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertEquals(listOf<DeepIDVException.Kind?>(DeepIDVException.Kind.NETWORK), reports.kinds())
    }

    @Test fun `a not-live face is a result, not an error`() = runTest {
        val service = StubCustomFaceLivenessService(
            movementScript,
            result = FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 12.0, false),
        )
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        assertEquals(false, reports.all.single().getOrThrow().passed)
        val state = assertIs<CustomFaceLivenessModel.State.Finished>(model.state.value)
        assertFalse(state.result.passed)
    }

    @Test fun `abandon stops the attempt without reporting`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val service = StubCustomFaceLivenessService(movementScript).apply { fetchGate = gate }
        val reports = Reports()
        val model = capturing(service, reports)
        model.submit(listOf(frame), timeline, null)
        advanceUntilIdle()
        model.abandon()
        gate.complete(Unit)
        model.cancel()
        model.retry()
        advanceUntilIdle()
        assertTrue(reports.all.isEmpty())
        assertEquals(1, service.createCount)
    }

    @Test fun `back is owned only while an attempt is in progress`() {
        val session = com.deepidv.CustomLivenessSession("lv-1", movementScript)
        val owns = listOf(
            CustomFaceLivenessModel.State.Idle,
            CustomFaceLivenessModel.State.Creating,
            CustomFaceLivenessModel.State.Capturing(session),
            CustomFaceLivenessModel.State.Uploading,
            CustomFaceLivenessModel.State.Fetching,
        )
        val released = listOf(
            CustomFaceLivenessModel.State.PermissionDenied,
            CustomFaceLivenessModel.State.Cancelled,
            CustomFaceLivenessModel.State.Finished(FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 90.0, true)),
            CustomFaceLivenessModel.State.Failed(DeepIDVException.network("x")),
        )
        assertTrue(owns.all { it.ownsBack })
        assertTrue(released.none { it.ownsBack })
    }
}
