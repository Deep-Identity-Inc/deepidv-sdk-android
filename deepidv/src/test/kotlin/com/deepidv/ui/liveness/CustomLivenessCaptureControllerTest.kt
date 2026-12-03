package com.deepidv.ui.liveness

import com.deepidv.ChallengeScript
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.face.FakeFaceCameraController
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.selfie.FaceQuality
import com.deepidv.ui.capture.selfie.SyntheticFaceEvaluator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The liveness run loop against a scripted camera, in virtual time: 50 ms
 * between frames, so frame n arrives at (n + 1) × 50 ms.
 */
class CustomLivenessCaptureControllerTest {

    /** Hands back one byte, the frame's index, and records every index it saw. */
    private class RecordingEncoder(private val failOnCall: Int? = null) : StillEncoder {
        val indices = mutableListOf<Int>()
        private var calls = 0
        override fun encode(frame: com.deepidv.ui.capture.CameraFrame): FileInput {
            calls++
            if (calls == failOnCall) throw IllegalStateException("encode failed")
            indices += frame.index
            return FileInput.Bytes(byteArrayOf(frame.index.toByte()))
        }
    }

    private fun centred(n: Int = 20) = List(n) { face(0.30) }

    /** Widths 0.30 to 0.56 in steps of 0.02. */
    private fun growing() = List(14) { face(0.30 + 0.02 * it) }

    private fun TestScope.controller(
        camera: FakeFaceCameraController,
        script: ChallengeScript,
        encoder: StillEncoder = RecordingEncoder(),
    ) = CustomLivenessCaptureController(
        camera = camera,
        evaluator = SyntheticFaceEvaluator(),
        encoder = encoder,
        script = script,
        timeSource = testScheduler.timeSource,
    )

    private suspend fun runFailing(controller: CustomLivenessCaptureController): DeepIDVException =
        assertFailsWith<DeepIDVException> { controller.run() }

    @Test
    fun `the timeline encodes like iOS`() {
        // iOS: TimelineEntry Encodable (JSONEncoder of [TimelineEntry])
        assertEquals(
            """[{"index":0,"atMs":1050,"kind":"checkpoint","value":"0.0"}]""",
            encodeTimeline(listOf(TimelineEntry(0, 1050, "checkpoint", "0.0"))).decodeToString(),
        )
        assertEquals("[]", encodeTimeline(emptyList()).decodeToString())
    }

    @Test
    fun `timeline strings are JSON-escaped`() {
        // iOS: TimelineEntry Encodable (JSONEncoder escapes strings)
        assertEquals(
            """[{"index":1,"atMs":2,"kind":"k\"\\","value":"a\nb\u0001"},{"index":2,"atMs":3,"kind":"color","value":"#FF0000"}]""",
            encodeTimeline(
                listOf(
                    TimelineEntry(1, 2, "k\"\\", "a\nb\u0001"),
                    TimelineEntry(2, 3, "color", "#FF0000"),
                ),
            ).decodeToString(),
        )
    }

    @Test
    fun `a movement run captures four checkpoints in order`() = runTest {
        // iOS: CustomLivenessCaptureController.runMovement
        val camera = FakeFaceCameraController.ofFaces(centred() + growing())
        val encoder = RecordingEncoder()
        val controller = controller(camera, movementScript, encoder)

        val result = controller.run()

        assertEquals(4, result.frames.size)
        assertEquals(listOf("0.0", "0.33", "0.66", "1.0"), result.timeline.map { it.value })
        assertEquals(listOf("checkpoint"), result.timeline.map { it.kind }.distinct())
        assertEquals(listOf(0, 1, 2, 3), result.timeline.map { it.index })
        assertEquals(1050, result.timeline[0].atMs)
        assertEquals(1.0, controller.state.value.progress)
        assertTrue(controller.state.value.centeringDone)
        assertEquals(20, camera.framesEmittedAtRecordingStart)
        assertEquals(1, camera.stopRecordingCount)
        assertSame(camera.clip, result.clip)
        assertTrue(camera.stopped)
        // The stills, not the streamed frames, were encoded.
        assertEquals(listOf(1001, 1002, 1003, 1004), encoder.indices)
    }

    @Test
    fun `a failed still on a checkpoint falls back to the streamed frame`() = runTest {
        // iOS: CustomLivenessCaptureController.captureStillData (fallback: frame)
        val camera = FakeFaceCameraController.ofFaces(centred() + growing())
        camera.stillErrorOnCalls = setOf(1)
        val encoder = RecordingEncoder()

        val result = controller(camera, movementScript, encoder).run()

        assertEquals(4, result.frames.size)
        assertTrue(encoder.indices[0] < 1000, "streamed frame expected, got ${encoder.indices[0]}")
        assertEquals(20, encoder.indices[0])
    }

    @Test
    fun `the light run flashes each colour then captures 200 ms later`() = runTest {
        // iOS: CustomLivenessCaptureController.runLight
        val camera = FakeFaceCameraController.ofFaces(centred())
        val controller = controller(camera, lightScript)
        val colours = mutableListOf<String?>()
        val progress = mutableListOf<Double>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.state.map { it.activeColor }.distinctUntilChanged().collect { colours += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.state.map { it.progress }.distinctUntilChanged().collect { progress += it }
        }

        val result = controller.run()

        val hexes = lightScript.steps.map { it.color }
        assertEquals(listOf(1200, 2200, 3200, 4200), result.timeline.map { it.atMs })
        assertEquals(hexes, result.timeline.map { it.value })
        assertEquals(listOf("color"), result.timeline.map { it.kind }.distinct())
        assertEquals(listOf<String?>(null) + hexes + listOf(null), colours)
        assertNull(controller.state.value.activeColor)
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), progress)
        assertTrue(camera.stopped)
    }

    @Test
    fun `light locks exposure for the flashes and releases it`() = runTest {
        // iOS: no equivalent (Android Decision 2: AE/AWB lock for the light challenge only)
        val camera = FakeFaceCameraController.ofFaces(centred())

        controller(camera, lightScript).run()

        assertEquals(listOf(true, false), camera.lockHistory)
    }

    @Test
    fun `a movement run never locks exposure`() = runTest {
        // iOS: no equivalent (Android Decision 2: AE/AWB lock for the light challenge only)
        val camera = FakeFaceCameraController.ofFaces(centred() + growing())

        controller(camera, movementScript).run()

        assertEquals(emptyList(), camera.lockHistory)
    }

    @Test
    fun `a failed still during the light run drops that frame`() = runTest {
        // iOS: CustomLivenessCaptureController.captureStillData (fallback: nil)
        val camera = FakeFaceCameraController.ofFaces(centred())
        camera.stillErrorOnCalls = setOf(2)

        val result = controller(camera, lightScript).run()

        val hexes = lightScript.steps.map { it.color }
        assertEquals(3, result.frames.size)
        assertEquals(listOf(0, 1, 2), result.timeline.map { it.index })
        assertEquals(listOf(hexes[0], hexes[2], hexes[3]), result.timeline.map { it.value })
    }

    @Test
    fun `a camera that cannot lock exposure still runs the light check`() = runTest {
        // iOS: no equivalent (Review Focus 2: the lock is best-effort)
        val camera = FakeFaceCameraController.ofFaces(centred())
        camera.lockError = IllegalStateException("no Camera2 interop")

        val result = controller(camera, lightScript).run()

        assertEquals(4, result.frames.size)
        assertEquals(listOf(true, false), camera.lockHistory)
    }

    @Test
    fun `a run that captured no frames is a capture failure, not an empty upload`() = runTest {
        // iOS: no equivalent (Review Focus 1, Android Decision 6b)
        val camera = FakeFaceCameraController.ofFaces(centred())
        camera.stillErrorOnCalls = setOf(1, 2, 3, 4)

        val error = runFailing(controller(camera, lightScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals(CustomLivenessCaptureController.NO_FRAMES, error.message)
        assertTrue(camera.stopped)
        assertEquals(listOf(true, false), camera.lockHistory)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `cancelling mid-light stops the camera, releases the lock and never finalises the clip`() = runTest {
        // iOS: no equivalent (Review Focus 1-2: the lock and the camera are released on cancel)
        val camera = FakeFaceCameraController.ofFaces(centred())
        val controller = controller(camera, lightScript)
        val run = launch { controller.run() }
        // Centred at 1 s; the first colour is up and its still is pending.
        advanceTimeBy(lightScript.steps.first().atMs.toLong() + 1_100L)
        runCurrent()
        assertEquals(listOf(true), camera.lockHistory)
        assertTrue(controller.state.value.activeColor != null)

        run.cancel()
        run.join()

        assertTrue(camera.stopped)
        assertEquals(listOf(true, false), camera.lockHistory)
        assertEquals(1, camera.startRecordingCount)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `no face for twenty seconds ends the run`() = runTest {
        // iOS: CustomLivenessCaptureController.run (framingTimeout)
        val camera = FakeFaceCameraController.ofFaces(List(500) { FaceQuality(0) })

        val error = runFailing(controller(camera, movementScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals(CustomLivenessCaptureController.NO_FACE, error.message)
        assertTrue(camera.stopped)
        assertEquals(0, camera.startRecordingCount)
        assertEquals(0, camera.stopRecordingCount)
        // Frame 400 is the first to arrive past 20 s (at 20.05 s).
        assertEquals(20_050L, testScheduler.currentTime)
    }

    @Test
    fun `a camera that closes before centering ends the run`() = runTest {
        // iOS: CustomLivenessCaptureController.run (guard centeringDone)
        val camera = FakeFaceCameraController.ofFaces(List(5) { FaceQuality(0) })

        val error = runFailing(controller(camera, movementScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals(CustomLivenessCaptureController.NO_FACE, error.message)
        assertTrue(camera.stopped)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `movement that stalls for ten seconds times out`() = runTest {
        // iOS: CustomLivenessCaptureController.runMovement (movementTimeout)
        val camera = FakeFaceCameraController.ofFaces(centred() + List(300) { face(0.30) })

        val error = runFailing(controller(camera, movementScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals(CustomLivenessCaptureController.TIMED_OUT, error.message)
        assertTrue(camera.stopped)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `a camera that closes mid-movement is a capture failure`() = runTest {
        // iOS: no equivalent (Android Decision 6a: iOS returns a partial result)
        val camera = FakeFaceCameraController.ofFaces(centred() + listOf(face(0.30), face(0.40)))

        val error = runFailing(controller(camera, movementScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals(CustomLivenessCaptureController.STREAM_ENDED, error.message)
        assertTrue(camera.stopped)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `an encoder that fails drops the frame`() = runTest {
        // iOS: CustomLivenessCaptureController.captureStillData (encode failure returns nil)
        val camera = FakeFaceCameraController.ofFaces(centred() + growing())

        val result = controller(camera, movementScript, RecordingEncoder(failOnCall = 2)).run()

        assertEquals(3, result.frames.size)
        assertEquals(listOf("0.0", "0.66", "1.0"), result.timeline.map { it.value })
        assertEquals(listOf(0, 1, 2), result.timeline.map { it.index })
        assertContentEquals(byteArrayOf(1001.toByte()), result.frames[0])
    }

    @Test
    fun `a camera that will not open is a capture failure`() = runTest {
        // iOS: CustomLivenessCaptureController.run (try await controller.start())
        val camera = FakeFaceCameraController.ofFaces(centred())
        camera.startError = IllegalStateException("in use")

        val error = runFailing(controller(camera, movementScript))

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals("Unable to start the camera.", error.message)
        assertEquals(0, camera.stopRecordingCount)
    }

    @Test
    fun `the timeouts match iOS`() {
        // iOS: CustomLivenessCaptureController.framingTimeout / movementTimeout / lightCaptureLagMs
        assertEquals(20_000L, CustomLivenessCaptureController.FRAMING_TIMEOUT.inWholeMilliseconds)
        assertEquals(10_000L, CustomLivenessCaptureController.MOVEMENT_TIMEOUT.inWholeMilliseconds)
        assertEquals(200.milliseconds, CustomLivenessCaptureController.LIGHT_CAPTURE_LAG)
    }
}
