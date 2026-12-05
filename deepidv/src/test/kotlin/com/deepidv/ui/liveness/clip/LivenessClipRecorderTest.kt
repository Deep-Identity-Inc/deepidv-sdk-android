package com.deepidv.ui.liveness.clip

import com.deepidv.ui.capture.ColorFrame
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivenessClipRecorderTest {

    private fun frame(i: Int) = ColorFrame(
        width = 4,
        height = 2,
        rotationDegrees = 270,
        nv21 = ByteArray(12),
        timestampNanos = i * 33_000_000L,
    )

    private fun TestScope.recorder(factory: ClipEncoderFactory) =
        LivenessClipRecorder(factory, StandardTestDispatcher(testScheduler))

    private val FakeClipEncoder.frameNumbers get() = encoded.map { (it.first / 33_000_000L).toInt() }

    @Test
    fun `records frames into an mp4`() = runTest {
        // iOS: recordsFramesIntoAnMp4
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        repeat(6) { recorder.append(frame(it)) }
        val clip = recorder.finish()

        assertNotNull(clip)
        val encoder = factory.encoder!!
        assertEquals(6, encoder.encoded.size)
        assertEquals(listOf(0L, 33_000L, 66_000L, 99_000L, 132_000L, 165_000L), encoder.encoded.map { it.second })
        assertEquals(listOf(Triple(4, 2, 270)), factory.creates)
        assertEquals(1, encoder.finishCount)
        assertTrue(encoder.released)
    }

    @Test
    fun `finishing with no frames returns nothing`() = runTest {
        // iOS: finishWithNoFramesReturnsNil
        val factory = FakeClipEncoderFactory()

        assertNull(recorder(factory).finish())
        assertTrue(factory.creates.isEmpty())
    }

    @Test
    fun `a backlog keeps only the newest twelve`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        repeat(15) { recorder.append(frame(it)) }
        recorder.finish()

        assertEquals((3..14).toList(), factory.encoder!!.frameNumbers)
    }

    @Test
    fun `frames drain in the background while recording`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        repeat(15) {
            recorder.append(frame(it))
            testScheduler.runCurrent()
        }

        assertEquals((0..14).toList(), factory.encoder!!.frameNumbers)
    }

    @Test
    fun `frames after finish are ignored`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        repeat(3) { recorder.append(frame(it)) }
        recorder.finish()
        recorder.append(frame(3))
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(0, 1, 2), factory.encoder!!.frameNumbers)
    }

    @Test
    fun `an encoder that fails mid-clip yields no clip`() = runTest {
        val factory = FakeClipEncoderFactory(FakeClipEncoder(failOnEncodeAt = 2))
        val recorder = recorder(factory)

        repeat(6) { recorder.append(frame(it)) }

        assertNull(recorder.finish())
        assertTrue(factory.encoder!!.released)
        assertEquals(0, factory.encoder.finishCount)
    }

    @Test
    fun `no encoder means no clip`() = runTest {
        val factory = FakeClipEncoderFactory(encoder = null)
        val recorder = recorder(factory)

        repeat(3) { recorder.append(frame(it)) }

        assertNull(recorder.finish())
        assertEquals(1, factory.creates.size)
    }

    @Test
    fun `a factory that throws means no clip`() = runTest {
        val factory = FakeClipEncoderFactory(throwOnCreate = true)
        val recorder = recorder(factory)

        repeat(3) { recorder.append(frame(it)) }

        assertNull(recorder.finish())
        assertEquals(1, factory.creates.size)
    }

    @Test
    fun `cancel discards the clip`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        recorder.append(frame(0))
        testScheduler.runCurrent()
        recorder.cancel()

        assertNull(recorder.finish())
        testScheduler.advanceUntilIdle()
        assertTrue(factory.encoder!!.released)
        assertEquals(0, factory.encoder.finishCount)
    }

    @Test
    fun `cancel releases the encoder on the recorder's dispatcher, not the caller's thread`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        recorder.append(frame(0))
        testScheduler.runCurrent()
        recorder.cancel()

        assertFalse(factory.encoder!!.released)
        testScheduler.runCurrent()
        assertTrue(factory.encoder.released)
    }

    @Test
    fun `a cancel that lands during finish discards the clip`() = runTest {
        val encoder = FakeClipEncoder()
        val factory = FakeClipEncoderFactory(encoder)
        val recorder = recorder(factory)
        encoder.onFinish = recorder::cancel

        recorder.append(frame(0))

        assertNull(recorder.finish())
        testScheduler.advanceUntilIdle()
        assertTrue(encoder.released)
        assertEquals(1, encoder.finishCount)
    }

    @Test
    fun `cancel while frames are queued encodes none of them`() = runTest {
        val factory = FakeClipEncoderFactory()
        val recorder = recorder(factory)

        recorder.append(frame(0))
        testScheduler.runCurrent()
        repeat(4) { recorder.append(frame(it + 1)) }
        recorder.cancel()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(0), factory.encoder!!.frameNumbers)
        assertTrue(factory.encoder.released)
    }

    @Test
    fun `the clip bytes are the encoder's`() = runTest {
        val bytes = byteArrayOf(1, 2, 3)
        val factory = FakeClipEncoderFactory(FakeClipEncoder(result = bytes))
        val recorder = recorder(factory)

        recorder.append(frame(0))

        assertContentEquals(bytes, recorder.finish())
    }
}
