package com.deepidv.ui.liveness

import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.liveness.clip.FakeClipEncoderFactory
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MovementReplayRecorderTest {

    private fun frame(timestampNanos: Long = 0L) = ColorFrame(
        width = 4,
        height = 2,
        rotationDegrees = 90,
        nv21 = ByteArray(12),
        timestampNanos = timestampNanos,
    )

    private fun TestScope.replayRecorder(
        factory: FakeClipEncoderFactory,
        clockNanos: () -> Long = { 0L },
        onFinished: () -> Unit = {},
    ) = MovementReplayRecorder(
        LivenessClipRecorder(factory, StandardTestDispatcher(testScheduler)),
        clockNanos,
        onFinished,
    )

    @Test
    fun `records frames into an mp4`() = runTest {
        // iOS: recordsFramesIntoAnMp4
        val factory = FakeClipEncoderFactory()
        var now = 0L
        val recorder = replayRecorder(factory, clockNanos = { now.also { now += 33_000_000L } })

        repeat(6) { recorder.appendFrame(frame()) }

        assertNotNull(recorder.finish())
        assertEquals(6, factory.encoder!!.encoded.size)
        assertEquals(listOf(Triple(4, 2, 90)), factory.creates)
    }

    @Test
    fun `finishing with no frames returns nothing`() = runTest {
        // iOS: finishWithNoFramesReturnsNil
        assertNull(replayRecorder(FakeClipEncoderFactory()).finish())
    }

    @Test
    fun `frames are stamped with the host clock`() = runTest {
        val factory = FakeClipEncoderFactory()
        val ticks = ArrayDeque(listOf(0L, 33_000_000L, 66_000_000L))
        val recorder = replayRecorder(factory, clockNanos = { ticks.removeFirst() })

        // The frame's own timestamps are ignored; only the host clock counts.
        recorder.appendFrame(frame(timestampNanos = 9_000_000_000L))
        recorder.appendFrame(frame(timestampNanos = 1L))
        recorder.appendFrame(frame(timestampNanos = 5L))
        recorder.finish()

        val encoded = factory.encoder!!.encoded
        assertEquals(listOf(0L, 33_000_000L, 66_000_000L), encoded.map { it.first })
        assertEquals(listOf(0L, 33_000L, 66_000L), encoded.map { it.second })
    }

    @Test
    fun `finishing hands back the background thread exactly once`() = runTest {
        var finished = 0
        val recorder = replayRecorder(FakeClipEncoderFactory(), onFinished = { finished++ })
        recorder.appendFrame(frame())

        recorder.finish()
        assertEquals(1, finished)
        assertNull(recorder.finish())
        assertEquals(1, finished)
    }

    @Test
    fun `a second finish neither finishes the clip again nor reports done again`() = runTest {
        var finished = 0
        val factory = FakeClipEncoderFactory()
        val recorder = replayRecorder(factory, onFinished = { finished++ })
        recorder.appendFrame(frame())

        assertNotNull(recorder.finish())
        assertNull(recorder.finish())

        assertEquals(1, factory.encoder!!.finishCount)
        assertEquals(1, finished)
    }

    @Test
    fun `frames after finish are ignored`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = replayRecorder(factory)
        recorder.appendFrame(frame())
        recorder.finish()

        recorder.appendFrame(frame())
        testScheduler.advanceUntilIdle()

        assertEquals(1, factory.encoder!!.encoded.size)
    }
}
