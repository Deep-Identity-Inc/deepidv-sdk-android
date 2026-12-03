package com.deepidv.ui.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

private val duplicate = AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.ManualReview)

private fun jpeg(): FileInput = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))

private class Harness(
    val scope: TestScope,
    val check: suspend (FileInput) -> AntiCheatResult = { duplicate },
) {
    val results = mutableListOf<Result<AntiCheatResult>>()
    var checks = 0
    val model = AntiCheatModel(
        scope = scope,
        check = { image ->
            checks++
            check(image)
        },
        onResult = { results += it },
    )
    val failureKind: DeepIDVException.Kind?
        get() = (results.lastOrNull()?.exceptionOrNull() as? DeepIDVException)?.kind
}

class AntiCheatModelTest {

    @Test
    fun `capturedImageRunsCheckAndEmitsOnce`() {
        val scope = TestScope()
        val h = Harness(scope)

        assertEquals(AntiCheatModel.State.Idle, h.model.state.value)
        h.model.start()
        assertEquals(AntiCheatModel.State.Capturing, h.model.state.value)

        h.model.imageCaptured(jpeg())
        assertEquals(AntiCheatModel.State.Checking, h.model.state.value)
        scope.advanceUntilIdle()

        assertEquals(AntiCheatModel.State.Finished(duplicate), h.model.state.value)
        assertEquals(1, h.results.size)
        assertEquals(duplicate, h.results.last().getOrNull())
        assertEquals(1, h.checks)
    }

    @Test
    fun `startIsANoOpUnlessIdle`() {
        val scope = TestScope()
        val h = Harness(scope)

        h.model.start()
        h.model.imageCaptured(jpeg())
        h.model.start() // must not reset the in-flight check
        assertEquals(AntiCheatModel.State.Checking, h.model.state.value)
        scope.advanceUntilIdle()
        assertEquals(1, h.results.size)
    }

    @Test
    fun `captureFailureEmitsTheError`() {
        val scope = TestScope()
        val h = Harness(scope)

        h.model.start()
        h.model.captureFailed(DeepIDVException.cameraPermissionDenied("Camera access is required."))

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, h.failureKind)
        assertIs<AntiCheatModel.State.Failed>(h.model.state.value)
        assertEquals(0, h.checks)
    }

    @Test
    fun `checkFailureEmitsTheMappedError`() {
        val scope = TestScope()
        val h = Harness(scope, check = { throw DeepIDVException.notFound("Session not found") })

        h.model.start()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NOT_FOUND, h.failureKind)
    }

    @Test
    fun `retryReArmsForAFreshAttemptThatEmitsAgain`() {
        val scope = TestScope()
        val h = Harness(scope)

        h.model.start()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()
        assertEquals(1, h.results.size)

        h.model.retry()
        assertEquals(AntiCheatModel.State.Capturing, h.model.state.value)

        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()

        assertEquals(2, h.results.size)
        assertEquals(2, h.checks)
    }

    // MARK: - Android-only

    @Test
    fun `cancel while checking reports cancelled once and drops the late verdict`() {
        val scope = TestScope()
        val gate = CompletableDeferred<Unit>()
        // Ignores cancellation on purpose: the verdict arrives after the cancel.
        val h = Harness(scope, check = {
            try {
                gate.await()
            } catch (_: kotlinx.coroutines.CancellationException) {
            }
            duplicate
        })

        h.model.start()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()
        assertTrue(h.model.state.value.ownsBack)

        h.model.cancel()
        h.model.cancel()
        assertEquals(AntiCheatModel.State.Cancelled, h.model.state.value)
        assertFalse(h.model.state.value.ownsBack)
        assertEquals(1, h.results.size)
        assertEquals(DeepIDVException.Kind.CANCELLED, h.failureKind)

        gate.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(AntiCheatModel.State.Cancelled, h.model.state.value)
        assertEquals(1, h.results.size)
    }

    @Test
    fun `cancel after the attempt reported does nothing`() {
        val scope = TestScope()
        val finished = Harness(scope)
        finished.model.start()
        finished.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()
        finished.model.cancel()
        assertEquals(AntiCheatModel.State.Finished(duplicate), finished.model.state.value)
        assertEquals(1, finished.results.size)

        val failed = Harness(scope)
        failed.model.start()
        failed.model.captureFailed(DeepIDVException.cameraPermissionDenied("Camera access is required."))
        failed.model.cancel()
        assertIs<AntiCheatModel.State.Failed>(failed.model.state.value)
        assertEquals(1, failed.results.size)

        val cancelled = Harness(scope)
        cancelled.model.start()
        cancelled.model.cancel()
        cancelled.model.cancel()
        assertEquals(AntiCheatModel.State.Cancelled, cancelled.model.state.value)
        assertEquals(1, cancelled.results.size)
    }

    @Test
    fun `cancel while capturing reports cancelled once`() {
        val scope = TestScope()
        val h = Harness(scope)

        h.model.start()
        assertFalse(h.model.state.value.ownsBack, "back belongs to the capture")
        h.model.cancel()
        h.model.cancel()

        assertEquals(AntiCheatModel.State.Cancelled, h.model.state.value)
        assertEquals(1, h.results.size)
        assertEquals(DeepIDVException.Kind.CANCELLED, h.failureKind)
        assertEquals(0, h.checks)
    }

    @Test
    fun `cancel before start reports cancelled once`() {
        val scope = TestScope()
        val h = Harness(scope)

        h.model.cancel()
        h.model.start()

        assertEquals(AntiCheatModel.State.Cancelled, h.model.state.value)
        assertEquals(1, h.results.size)
        assertEquals(DeepIDVException.Kind.CANCELLED, h.failureKind)
    }

    @Test
    fun `retry mid-check drops the abandoned check's late result`() {
        val scope = TestScope()
        val first = CompletableDeferred<Unit>()
        var calls = 0
        // The first check ignores cancellation on purpose: its verdict arrives after the retry.
        val h = Harness(scope, check = {
            if (++calls == 1) {
                try {
                    first.await()
                } catch (_: kotlinx.coroutines.CancellationException) {
                }
                duplicate
            } else {
                CompletableDeferred<AntiCheatResult>().await()
            }
        })

        h.model.start()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()
        h.model.retry()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()

        first.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(AntiCheatModel.State.Checking, h.model.state.value)
        assertEquals(emptyList(), h.results)
        assertEquals(2, h.checks)
    }

    @Test
    fun `an unexpected throwable becomes network`() {
        val scope = TestScope()
        val boom = IOException("boom")
        val h = Harness(scope, check = { throw boom })

        h.model.start()
        h.model.imageCaptured(jpeg())
        scope.advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, h.failureKind)
        assertEquals(boom, h.results.last().exceptionOrNull()?.cause)
    }
}
