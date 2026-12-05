package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.liveness.clip.FakeClipEncoderFactory
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The plain-Kotlin core of the CameraX face camera: a hot frame stream that keeps
 * feeding the clip whether or not anyone collects, and completes on stop.
 *
 * iOS has no direct equivalent: AVFoundation's sample-buffer delegate both feeds
 * `LivenessClipRecorder` and the frame stream from one callback, which is what
 * this mirrors.
 */
class FaceFrameStreamTest {

    private val factory = FakeClipEncoderFactory()

    private fun TestScope.stream() = FaceFrameStream {
        LivenessClipRecorder(factory, StandardTestDispatcher(testScheduler))
    }

    private fun color(i: Int) = ColorFrame(
        width = 4,
        height = 2,
        rotationDegrees = 270,
        nv21 = ByteArray(12),
        timestampNanos = i * 33_000_000L,
    )

    private fun TestScope.collectInto(stream: FaceFrameStream, into: MutableList<CameraFrame>) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { stream.frames.toList(into) }

    @Test
    fun `delivered frames reach a collector with rising indices and their colour`() = runTest {
        // iOS: no equivalent (CameraController sample-buffer delegate)
        val stream = stream()
        val received = mutableListOf<CameraFrame>()
        collectInto(stream, received)
        runCurrent()

        val first = color(0)
        stream.deliver(first)
        stream.deliver(color(1))
        stream.deliver(color(2))
        runCurrent()

        assertEquals(listOf(0, 1, 2), received.map { it.index })
        assertTrue(received[0].color === first)
    }

    @Test
    fun `frames delivered while nobody collects are dropped, not queued`() = runTest {
        // iOS: no equivalent (hot stream)
        val stream = stream()
        stream.deliver(color(0))
        stream.deliver(color(1))

        val received = mutableListOf<CameraFrame>()
        collectInto(stream, received)
        runCurrent()
        stream.deliver(color(2))
        runCurrent()

        assertEquals(listOf(2), received.map { it.index })
    }

    @Test
    fun `a busy collector resumes on the newest frame`() = runTest {
        // iOS: alwaysDiscardsLateVideoFrames
        val stream = stream()
        val received = mutableListOf<Int>()
        val gate = CompletableDeferred<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            stream.frames.collect {
                received += it.index
                if (it.index == 0) gate.await()
            }
        }
        runCurrent()

        repeat(5) { stream.deliver(color(it)) }
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(0, 4), received)
    }

    @Test
    fun `stop completes the stream, even for a collection that starts afterwards`() = runTest {
        // iOS: no equivalent (CameraController.stop ends the frame stream)
        val stream = stream()
        val early = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { stream.frames.toList() }
        runCurrent()

        stream.stop()
        runCurrent()

        assertTrue(early.isCompleted)
        assertEquals(emptyList(), stream.frames.toList())
    }

    @Test
    fun `a recording gets every frame while nobody collects`() = runTest {
        // iOS: LivenessClipRecorder is fed from the capture callback, not the consumer
        val stream = stream()

        stream.startRecording()
        repeat(3) { stream.deliver(color(it)) }
        val clip = stream.stopRecording()

        assertNotNull(clip)
        assertEquals(3, factory.encoder!!.encoded.size)
    }

    @Test
    fun `starting a recording twice keeps the frames already recorded`() = runTest {
        // iOS: no equivalent (startRecording is idempotent)
        val stream = stream()

        stream.startRecording()
        stream.deliver(color(0))
        stream.startRecording()
        stream.deliver(color(1))
        stream.stopRecording()

        assertEquals(2, factory.encoder!!.encoded.size)
    }

    @Test
    fun `stopping without a recording gives no clip`() = runTest {
        // iOS: no equivalent
        assertNull(stream().stopRecording())
    }

    @Test
    fun `stop discards the recording and releases the encoder`() = runTest {
        // iOS: LivenessClipRecorder.cancel on camera stop
        val stream = stream()
        stream.startRecording()
        stream.deliver(color(0))
        runCurrent()

        stream.stop()
        runCurrent()

        assertNull(stream.stopRecording())
        assertTrue(factory.encoder!!.released)
    }

    @Test
    fun `nothing records or streams after stop`() = runTest {
        // iOS: no equivalent
        val stream = stream()
        stream.stop()

        stream.startRecording()
        stream.deliver(color(0))

        assertNull(stream.stopRecording())
        assertTrue(factory.creates.isEmpty())
    }
}
