package com.deepidv.ui.capture.selfie

import com.deepidv.ui.capture.CameraFrame

/**
 * Measures the face in a frame.
 *
 * The single point where pixels become numbers on the selfie path, and the one
 * place a better face detector would be swapped in. Nothing downstream knows
 * what produced a [FaceQuality].
 */
internal fun interface FaceFrameEvaluator {
    fun quality(frame: CameraFrame): FaceQuality
}

/**
 * Reads the face measurements straight off the frame instead of measuring them.
 *
 * Lets a test script a face drifting into position over a known number of
 * frames, which is the only way to assert on the stability count.
 */
internal class SyntheticFaceEvaluator : FaceFrameEvaluator {
    override fun quality(frame: CameraFrame): FaceQuality =
        frame.syntheticFace ?: FaceQuality(faceCount = 0)
}
