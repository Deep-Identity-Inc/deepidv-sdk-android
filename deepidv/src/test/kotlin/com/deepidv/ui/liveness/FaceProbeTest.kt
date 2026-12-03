package com.deepidv.ui.liveness

import com.deepidv.ui.capture.selfie.FaceQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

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
        val probe = probeFace(StandardTestDispatcher(testScheduler)) {
            FaceQuality(faceCount = 1, faceWidthRatio = 0.3, centerOffset = 0.05)
        }

        assertEquals(FaceProbe(faceCount = 1, widthRatio = 0.3, centerOffset = 0.05), probe)
    }

    @Test
    fun `a detector failure reads as no face`() = runTest {
        val probe = probeFace(StandardTestDispatcher(testScheduler)) { error("detector down") }

        assertSame(FaceProbe.NO_FACE, probe)
    }

    @Test
    fun `cancellation is rethrown, not read as no face`() = runTest {
        assertFailsWith<CancellationException> {
            probeFace(StandardTestDispatcher(testScheduler)) { throw CancellationException("gone") }
        }
    }

    @Test
    fun `detection runs on the work dispatcher, not the caller's`() = runTest {
        val work = RecordingDispatcher(StandardTestDispatcher(testScheduler))
        var ranOnWork = false

        probeFace(work) {
            ranOnWork = work.isDispatching
            FaceQuality(faceCount = 0)
        }

        assertTrue(work.dispatches > 0)
        assertTrue(ranOnWork)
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
