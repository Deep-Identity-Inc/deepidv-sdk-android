package com.deepidv.ui.liveness

import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.selfie.FaceQuality
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// iOS facelessBufferReportsNoFace runs the real detector, which needs ML Kit on a
// device; it moves to the Task 12 device checklist.
class FaceProbeTest {

    @Test
    fun `maps face quality fields`() {
        // iOS: mapsFaceQualityFields
        val probe = FaceProbe(FaceQuality(faceCount = 2, faceWidthRatio = 0.4, centerOffset = 0.1))

        assertEquals(2, probe.faceCount)
        assertEquals(0.4, probe.widthRatio)
        assertEquals(0.1, probe.centerOffset)
    }

    @Test
    fun `thresholds match the movement choreography`() {
        // iOS: thresholdsMatchTheMovementChoreography
        assertEquals(LivenessChoreography.MAX_CENTER_OFFSET, FaceProbe.CENTERED_MAX_OFFSET)
        assertEquals(LivenessChoreography.MIN_FACE_WIDTH_RATIO, FaceProbe.CENTERED_MIN_WIDTH)
        assertEquals(LivenessChoreography.TARGET_FACE_WIDTH_RATIO, FaceProbe.CLOSE_TARGET_WIDTH)
    }

    @Test
    fun `no face reads as zero faces`() {
        assertEquals(FaceProbe(faceCount = 0, widthRatio = 0.0, centerOffset = 1.0), FaceProbe.NO_FACE)
    }

    @Test
    fun `a probe maps the detector's reading`() = runTest {
        val probe = probeFace(StandardTestDispatcher(testScheduler), { frame() }) {
            FaceQuality(faceCount = 1, faceWidthRatio = 0.3, centerOffset = 0.05)
        }

        assertEquals(FaceProbe(faceCount = 1, widthRatio = 0.3, centerOffset = 0.05), probe)
    }

    @Test
    fun `the detector sees the owned copy of the frame`() = runTest {
        val copy = frame()
        var seen: ColorFrame? = null

        probeFace(StandardTestDispatcher(testScheduler), { copy }) { seen = it.color; FaceQuality(faceCount = 0) }

        assertSame(copy, seen)
    }

    @Test
    fun `a frame that cannot be copied reads as no face`() = runTest {
        var asked = false
        val unreadable = probeFace(StandardTestDispatcher(testScheduler), { null }) { asked = true; FaceQuality(1) }
        val throwing = probeFace(StandardTestDispatcher(testScheduler), { error("closed") }) { FaceQuality(1) }

        assertSame(FaceProbe.NO_FACE, unreadable)
        assertSame(FaceProbe.NO_FACE, throwing)
        assertFalse(asked)
    }

    @Test
    fun `a detector failure reads as no face`() = runTest {
        val probe = probeFace(StandardTestDispatcher(testScheduler), { frame() }) { error("detector down") }

        assertSame(FaceProbe.NO_FACE, probe)
    }

    @Test
    fun `cancellation is rethrown, not read as no face`() = runTest {
        assertFailsWith<CancellationException> {
            probeFace(StandardTestDispatcher(testScheduler), { frame() }) { throw CancellationException("gone") }
        }
    }

    @Test
    fun `copy and detection run on the work dispatcher, not the caller's`() = runTest {
        val work = RecordingDispatcher(StandardTestDispatcher(testScheduler))
        var copiedOnWork = false
        var detectedOnWork = false

        probeFace(work, { copiedOnWork = work.isDispatching; frame() }) {
            detectedOnWork = work.isDispatching
            FaceQuality(faceCount = 0)
        }

        assertTrue(copiedOnWork)
        assertTrue(detectedOnWork)
    }

    @Test
    fun `a detector that never answers reads as no face within the timeout`() = runBlocking {
        val interrupted = CountDownLatch(1)
        val started = System.nanoTime()

        val probe = probeFace(Dispatchers.Default, { frame() }, timeout = 100.milliseconds) {
            blockUntilInterrupted(interrupted)
        }

        assertSame(FaceProbe.NO_FACE, probe)
        assertTrue(System.nanoTime() - started < 1_000_000_000L)
        assertTrue(interrupted.await(1, TimeUnit.SECONDS))
    }

    @Test
    fun `cancelling a probe returns promptly and interrupts the detector`() = runBlocking {
        val entered = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val job = launch(Dispatchers.Default) {
            probeFace(Dispatchers.Default, { frame() }, timeout = 30.seconds) {
                entered.countDown()
                blockUntilInterrupted(interrupted)
            }
        }
        assertTrue(entered.await(1, TimeUnit.SECONDS))

        val stopped = withTimeoutOrNull(1.seconds) { job.cancelAndJoin() }

        assertNotNull(stopped)
        assertTrue(job.isCancelled)
        assertTrue(interrupted.await(1, TimeUnit.SECONDS))
    }

    private fun frame() = ColorFrame(width = 4, height = 2, rotationDegrees = 0, nv21 = ByteArray(12), timestampNanos = 0L)

    /** Stands in for a detector that never answers: blocks until interrupted, then reads as no face. */
    private fun blockUntilInterrupted(interrupted: CountDownLatch): FaceQuality {
        try {
            CountDownLatch(1).await()
        } catch (e: InterruptedException) {
            interrupted.countDown()
        }
        return FaceQuality(faceCount = 0)
    }

    /** Counts dispatches and marks while a task it dispatched is running. */
    private class RecordingDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
        var dispatches = 0
        var isDispatching = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            inner.dispatch(context, Runnable {
                isDispatching = true
                try {
                    block.run()
                } finally {
                    isDispatching = false
                }
            })
        }
    }
}
