package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.DocumentDetector
import com.deepidv.ui.capture.document.GradientProjectionDetector
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.LumaMetrics
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.capture.image.ImageCodec
import com.deepidv.ui.capture.image.PixelRect
import com.deepidv.ui.capture.image.StillCrop
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The live image work, over [codec] — the port of iOS's `CoreImageClassifierImaging`.
 *
 * Boxes and windows are worked out on the upright frame and mapped into the
 * colour frame's sensor orientation, so only that region is converted. The
 * codec promises `null` rather than an exception; any exception is still
 * treated as `null` here, so a bad image never escapes as a crash.
 */
internal class CodecClassifierImaging(
    private val codec: ImageCodec,
    private val detector: DocumentDetector = GradientProjectionDetector(),
) : ClassifierImaging {

    override fun prepare(frame: ColorFrame, box: NormRect?): PreparedFrame? {
        val (uprightWidth, uprightHeight) = StillCrop.uprightSize(frame.width, frame.height, frame.rotationDegrees)
        if (uprightWidth <= 0 || uprightHeight <= 0) return null
        val unit = ClassifierImages.cropRect(box, uprightWidth.toDouble() / uprightHeight)
        val upright = pixels(unit, uprightWidth, uprightHeight) ?: return null
        val stored = StillCrop.uprightToStored(upright, frame.width, frame.height, frame.rotationDegrees)
        // Encoding copies the pixels, so the camera's buffer is free once this returns.
        return orNull {
            codec.encodeColor(frame, stored, 0, ClassifierImages.DETECT_SIDE, ClassifierImages.DETECT_QUALITY)
        }?.let(::PreparedFrame)
    }

    override fun imageSize(frame: PreparedFrame): Pair<Int, Int>? = orNull { codec.jpegSize(frame.jpeg) }

    override fun detectImage(frame: PreparedFrame, rotation: Int): String? {
        val jpeg = if (StillCrop.normalised(rotation) == 0) {
            frame.jpeg
        } else {
            orNull {
                codec.transcode(frame.jpeg, null, rotation, ClassifierImages.DETECT_SIDE, ClassifierImages.DETECT_QUALITY)
            } ?: return null
        }
        return Base64.Default.encode(jpeg)
    }

    override fun keptFrame(frame: ColorFrame, window: GuideRect?): FileInput? {
        val (uprightWidth, uprightHeight) = StillCrop.uprightSize(frame.width, frame.height, frame.rotationDegrees)
        val crop = StillCrop.cropRect(uprightWidth, uprightHeight, window)?.let {
            StillCrop.uprightToStored(it, frame.width, frame.height, frame.rotationDegrees)
        }
        return orNull {
            codec.encodeColor(frame, crop, 0, ClassifierImages.KEPT_SIDE, ClassifierImages.KEPT_QUALITY)
        }?.let { FileInput.Bytes(it) }
    }

    override fun sharpness(photo: FileInput, frameWidth: Int, frameHeight: Int, window: GuideRect?, box: NormRect?): Double? {
        val jpeg = (photo as? FileInput.Bytes)?.bytes ?: return null
        val (photoWidth, photoHeight) = orNull { codec.jpegSize(jpeg) } ?: return null
        // Scale so the card is the size it is in the video frames, so both are
        // scored on the same grid.
        val targetWidth = ClassifierImages.scoringWidth(photoWidth, photoHeight, frameWidth, frameHeight, window)
        if (!(targetWidth > 0)) return null
        val plane = orNull { codec.lumaOf(jpeg, 0, targetWidth.roundToInt()) } ?: return null
        val region = box?.let { ClassifierImages.boxInPhoto(it, photoWidth, photoHeight, frameWidth, frameHeight, window) }
            ?: detector.detect(plane, emptyList())?.box
            ?: NormRect(0.05, 0.05, 0.95, 0.95)
        val score = LumaMetrics.sharpness(plane, region, LumaMetrics.stride(plane, region))
        return if (score > 0) score else null
    }

    override fun turnedOver(photo: FileInput): FileInput? {
        val jpeg = (photo as? FileInput.Bytes)?.bytes ?: return null
        return orNull {
            codec.transcode(jpeg, null, 180, Int.MAX_VALUE, ClassifierImages.KEPT_QUALITY)
        }?.let { FileInput.Bytes(it) }
    }

    /** [rect] in whole pixels covering it (iOS `CGRect.integral`), kept inside the image; `null` when empty. */
    private fun pixels(rect: NormRect, width: Int, height: Int): PixelRect? {
        val crop = PixelRect(
            left = max(0, floor(rect.left * width).toInt()),
            top = max(0, floor(rect.top * height).toInt()),
            right = min(width, ceil(rect.right * width).toInt()),
            bottom = min(height, ceil(rect.bottom * height).toInt()),
        )
        return if (crop.isEmpty) null else crop
    }

    /** [block]'s result, or `null` if the codec broke its promise and threw. */
    private inline fun <T> orNull(block: () -> T?): T? = try {
        block()
    } catch (_: Exception) {
        null
    }
}
