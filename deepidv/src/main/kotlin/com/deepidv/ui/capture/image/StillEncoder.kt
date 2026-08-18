package com.deepidv.ui.capture.image

import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame

/**
 * Turns a captured frame into something uploadable.
 *
 * A seam rather than a call, so a capture model can be driven by a test that
 * hands back canned bytes — or one that throws, to check the failure path — with
 * no image codec in sight.
 */
internal fun interface StillEncoder {
    /**
     * @throws com.deepidv.DeepIDVException when the frame holds nothing encodable.
     */
    fun encode(frame: CameraFrame): FileInput
}
