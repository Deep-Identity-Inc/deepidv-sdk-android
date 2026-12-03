package com.deepidv.ui.capture.image

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame

/**
 * The real encoder: JPEG bytes in, [FileInput.Bytes] out.
 *
 * A shutter frame arrives already upright and bounded, so it passes straight
 * through. An analysis frame does not — it is the fallback the model reaches for
 * when the shutter failed, and encoding its greyscale plane is what keeps a
 * failed still from ending the whole capture.
 */
internal class JpegStillEncoder : StillEncoder {

    override fun encode(frame: CameraFrame): FileInput = when {
        frame.jpeg != null -> FileInput.Bytes(frame.jpeg)
        frame.color != null -> FileInput.Bytes(ImageProcessor.encodeNv21(frame.color))
        frame.luma != null -> FileInput.Bytes(ImageProcessor.encodeGreyscale(frame.luma))
        else -> throw DeepIDVException.captureFailed("The captured frame held no image data.")
    }
}
