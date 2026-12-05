package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The box-to-reading mapping every face path shares (selfie, liveness, faceProbe).
 *
 * iOS has no direct test for this; the behaviour mirrors
 * `VisionFaceFrameEvaluator.quality(of:)`: widest face leads, width is a share of
 * the upright frame width, offset is the distance of the box centre from the
 * frame centre in normalised units.
 */
class FaceGeometryTest {

    private val centred = FaceBox(120f, 200f, 360f, 440f)

    @Test
    fun `no box is no face`() {
        // iOS: VisionFaceFrameEvaluator.quality(of:) — no results
        assertEquals(FaceQuality(0), faceQuality(emptyList(), 640, 480, 0))
    }

    @Test
    fun `a centred box reads its width and no offset`() {
        // iOS: VisionFaceFrameEvaluator.quality(of:) — box.width, midX/midY
        val q = faceQuality(listOf(centred), 480, 640, 0)
        assertEquals(1, q.faceCount)
        assertEquals(0.5, q.faceWidthRatio, 1e-9)
        assertEquals(0.0, q.centerOffset, 1e-9)
    }

    @Test
    fun `a sideways sensor frame is measured upright`() {
        // iOS: Vision is handed an upright buffer; ML Kit boxes come in the
        // rotated (upright) space, so the sensor W×H must be swapped to match.
        for (rotation in listOf(90, 270)) {
            val q = faceQuality(listOf(centred), 640, 480, rotation)
            assertEquals(1, q.faceCount, "rotation $rotation")
            assertEquals(0.5, q.faceWidthRatio, 1e-9, "rotation $rotation")
            assertEquals(0.0, q.centerOffset, 1e-9, "rotation $rotation")
        }
    }

    @Test
    fun `the widest face leads and every face counts`() {
        // iOS: VisionFaceFrameEvaluator.quality(of:) — faces.max by width
        val narrow = FaceBox(0f, 0f, 96f, 96f)
        val q = faceQuality(listOf(narrow, centred), 480, 640, 0)
        assertEquals(2, q.faceCount)
        assertEquals(0.5, q.faceWidthRatio, 1e-9)
        assertEquals(0.0, q.centerOffset, 1e-9)
    }

    @Test
    fun `calibration scales width but not offset`() {
        val offCentre = FaceBox(240f, 360f, 480f, 600f)
        val plain = faceQuality(listOf(offCentre), 480, 640, 0)
        val q = faceQuality(listOf(offCentre), 480, 640, 0, widthCalibration = 0.8)
        assertEquals(0.4, q.faceWidthRatio, 1e-9)
        assertEquals(plain.centerOffset, q.centerOffset, 1e-9)
    }

    @Test
    fun `an off-centre box reports its distance`() {
        // iOS: VisionFaceFrameEvaluator.quality(of:) — sqrt(dx² + dy²)
        val box = FaceBox(240f, 360f, 480f, 600f) // centre (360, 480)
        val q = faceQuality(listOf(box), 480, 640, 0)
        assertEquals(hypot(0.25, 0.25), q.centerOffset, 1e-9)
    }
}
