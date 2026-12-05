package com.deepidv.ui.capture.face

import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

/**
 * The face camera seam: the 30 fps range pick and the scripted fake the
 * liveness run loop is tested against.
 */
class FaceCameraControllerTest {

    private fun faces(count: Int) = List(count) { FaceQuality(faceCount = 1, faceWidthRatio = 0.3, centerOffset = 0.0) }

    @Test
    fun `thirty fixed is preferred`() {
        // iOS: CameraController.applyFrameRateLock — pins min = max frame duration to 1/fps
        assertEquals(30..30, chooseAeFpsRange(listOf(15..30, 30..30, 24..24)))
    }

    @Test
    fun `the best fixed rate at or above 24 is next`() {
        // iOS: no direct equivalent; AVFoundation pins any rate the format supports
        assertEquals(24..24, chooseAeFpsRange(listOf(15..30, 24..24, 15..15)))
    }

    @Test
    fun `a variable range containing thirty is the fallback`() {
        // iOS: CameraController.applyFrameRateLock — ranges.contains { maxFrameRate >= fps }
        assertEquals(15..30, chooseAeFpsRange(listOf(7..30, 15..30)))
    }

    @Test
    fun `nothing usable leaves the default`() {
        // iOS: CameraController.applyFrameRateLock — no range reaches fps, nothing is pinned
        assertNull(chooseAeFpsRange(listOf(7..15)))
    }

    @Test
    fun `the fake resumes where the last collection stopped`() = runTest {
        // iOS: no equivalent (test double for the live loop's centre-then-move collections)
        val camera = FakeFaceCameraController.ofFaces(faces(5))

        assertEquals(listOf(0, 1), camera.frames.take(2).toList().map { it.index })
        assertEquals(listOf(2, 3, 4), camera.frames.toList().map { it.index })
    }

    @Test
    fun `the fake records when recording started`() = runTest {
        // iOS: no equivalent (test double)
        val camera = FakeFaceCameraController.ofFaces(faces(5))

        camera.frames.take(3).toList()
        camera.startRecording()

        assertEquals(3, camera.framesEmittedAtRecordingStart)
        assertEquals(1, camera.startRecordingCount)
    }

    @Test
    fun `starting a recording twice keeps the first start`() = runTest {
        // iOS: no equivalent (test double; startRecording is idempotent)
        val camera = FakeFaceCameraController.ofFaces(faces(5))

        camera.startRecording()
        camera.frames.take(2).toList()
        camera.startRecording()

        assertEquals(0, camera.framesEmittedAtRecordingStart)
    }

    @Test
    fun `a recording hands back the scripted clip once`() = runTest {
        // iOS: no equivalent (test double)
        val camera = FakeFaceCameraController.ofFaces(faces(1)).apply { clip = byteArrayOf(4, 2) }

        camera.startRecording()

        assertContentEquals(byteArrayOf(4, 2), camera.stopRecording())
        assertNull(camera.stopRecording())
        assertEquals(2, camera.stopRecordingCount)
    }

    @Test
    fun `stopping the camera discards the recording`() = runTest {
        // iOS: no equivalent (test double; stop() discards any recording)
        val camera = FakeFaceCameraController.ofFaces(faces(1))

        camera.startRecording()
        camera.stop()

        assertNull(camera.stopRecording())
    }

    @Test
    fun `stills fail only on the nominated calls`() = runTest {
        // iOS: no equivalent (test double)
        val camera = FakeFaceCameraController.ofFaces(faces(1))
        camera.stillErrorOnCalls = setOf(2)

        val first = camera.captureStill()
        assertFailsWith<DeepIDVException> { camera.captureStill() }
        val third = camera.captureStill()

        assertEquals(1001, first.index)
        assertContentEquals(byteArrayOf(1), first.jpeg)
        assertEquals(1003, third.index)
        assertEquals(3, camera.stillCount)
    }

    @Test
    fun `a still after stop fails fast`() = runTest {
        // iOS: no equivalent (test double mirrors FaceCameraXController's stopped camera)
        val camera = FakeFaceCameraController.ofFaces(faces(1))
        camera.stop()

        assertFailsWith<DeepIDVException> { camera.captureStill() }
    }

    @Test
    fun `locks are recorded and a scripted lock error breaks the contract`() {
        // iOS: no equivalent (test double; lockError lets the caller's guard be tested)
        val camera = FakeFaceCameraController.ofFaces(faces(1))

        camera.setExposureAndWhiteBalanceLocked(true)
        camera.lockError = IllegalStateException("no lock")
        assertFailsWith<IllegalStateException> { camera.setExposureAndWhiteBalanceLocked(false) }

        assertEquals(listOf(true, false), camera.lockHistory)
    }

    @Test
    fun `a scripted start error stops the camera opening`() = runTest {
        // iOS: no equivalent (test double)
        val camera = FakeFaceCameraController.ofFaces(faces(1))
        camera.startError = DeepIDVException.captureFailed("Unable to start the camera.")

        assertFailsWith<DeepIDVException> { camera.start() }
        assertEquals(0, camera.startCount)
    }
}
