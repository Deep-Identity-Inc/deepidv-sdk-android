package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.classifier.CaptureFramePicker
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.document.LumaMetrics
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.capture.image.DocumentStillEncoder
import com.deepidv.ui.capture.image.ImageIoCodec
import com.deepidv.ui.capture.image.PixelRect
import com.deepidv.ui.capture.image.StillCrop
import com.deepidv.ui.capture.image.colorFrameOf
import com.deepidv.ui.capture.image.idCardWindow
import com.deepidv.ui.capture.image.syntheticPhoto
import com.deepidv.ui.capture.image.syntheticScene
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ports of theClassifierCropGrowsTheBoxAndFallsBackToTheMiddle
// (DocumentClassifierScannerTests) and DocumentStillCropTests 9–12, plus the
// Android-only checks of the bytes the classifier gets. Pixels go through
// ImageIoCodec; Android's coordinates run top-down, so there is no bottom-up flip.
class ClassifierImagingTest {

    private val imaging = CodecClassifierImaging(ImageIoCodec())

    // iOS: theClassifierCropGrowsTheBoxAndFallsBackToTheMiddle
    @Test
    fun `the classifier crop grows the box and falls back to the middle`() {
        val crop = ClassifierImages.cropRect(NormRect(0.2, 0.4, 0.6, 0.6), frameAspect = 0.75)
        assertTrue(abs(crop.left - 0.1) < 1e-9 && abs(crop.width - 0.6) < 1e-9, "$crop")
        assertTrue(abs(crop.top - 0.35) < 1e-9 && abs(crop.height - 0.3) < 1e-9, "$crop")
        val clamped = ClassifierImages.cropRect(NormRect(0.0, 0.0, 0.9, 0.9), frameAspect = 0.75)
        assertEquals(NormRect(0.0, 0.0, 1.0, 1.0), clamped)
        val middle = ClassifierImages.cropRect(null, frameAspect = 0.75)
        assertTrue(abs(middle.centerX - 0.5) < 1e-9 && abs(middle.centerY - 0.5) < 1e-9, "$middle")
    }

    // iOS: keptVideoFramesAreCutToTheSameFrame
    @Test
    fun `kept video frames are cut to the same frame`() {
        val frame = idCardWindow(834f, 1194f)
        val crop = assertNotNull(StillCrop.cropRect(1440, 1920, frame))
        val scene = syntheticScene(1440, 1920, card = PixelRect(200, 700, 1240, 1220))
        // Android: the colour frame is stored sensor-side up, so every stored turn is checked.
        for (rotation in listOf(0, 90, 180, 270)) {
            val kept = assertNotNull(imaging.keptFrame(colorFrameOf(scene, rotation), frame), "rotation $rotation")
            val image = decode(kept)
            assertTrue(image.width == crop.width && image.height == crop.height, "rotation $rotation: ${image.width}x${image.height}")
            assertTrue(image.width > image.height)
        }
    }

    // iOS: aPhotoCutToTheFrameIsScaledToTheFramesWidthInTheVideo
    @Test
    fun `a photo cut to the frame is scaled to the frame's width in the video`() {
        val frame = idCardWindow(393f, 852f)
        val crop = assertNotNull(StillCrop.cropRect(VIDEO_WIDTH, VIDEO_HEIGHT, frame))
        val cutWidth = (crop.width * 2.4).roundToInt()
        val cutHeight = (crop.height * 2.4).roundToInt()
        assertEquals(
            crop.width.toDouble(),
            ClassifierImages.scoringWidth(cutWidth, cutHeight, VIDEO_WIDTH, VIDEO_HEIGHT, frame),
        )
        assertTrue(crop.width < VIDEO_WIDTH * 0.75)
    }

    // iOS: aPhotoSentWholeIsScaledToTheWholeVideoWidth
    @Test
    fun `a photo sent whole is scaled to the whole video width`() {
        val frame = idCardWindow(393f, 852f)
        assertEquals(VIDEO_WIDTH.toDouble(), ClassifierImages.scoringWidth(3024, 4032, VIDEO_WIDTH, VIDEO_HEIGHT, frame))
        assertEquals(VIDEO_WIDTH.toDouble(), ClassifierImages.scoringWidth(3024, 4032, VIDEO_WIDTH, VIDEO_HEIGHT, null))
        assertEquals(0.0, ClassifierImages.scoringWidth(3024, 4032, 0, 0, frame))
    }

    // iOS: anEquallySharpPhotoIsNotSwappedForAVideoFrame
    @Test
    fun `an equally sharp photo is not swapped for a video frame`() {
        // A phone in portrait, where the frame is about two thirds of the photo's
        // width: the photo, cut to the frame, must score like the video frame of
        // the same scene, not as if it were enlarged to the whole video width.
        val frame = idCardWindow(393f, 852f)
        val video = lumaOf(scene(VIDEO_WIDTH, VIDEO_HEIGHT))
        val crop = assertNotNull(StillCrop.cropRect(VIDEO_WIDTH, VIDEO_HEIGHT, frame))
        val cardBox = NormRect(
            crop.left.toDouble() / VIDEO_WIDTH, crop.top.toDouble() / VIDEO_HEIGHT,
            crop.right.toDouble() / VIDEO_WIDTH, crop.bottom.toDouble() / VIDEO_HEIGHT,
        )
        val kept = LumaMetrics.sharpness(video, cardBox, LumaMetrics.stride(video, cardBox))

        val photo = DocumentStillEncoder(ImageIoCodec()).encode(
            CameraFrame(index = 0, jpeg = jpeg(scene(1512, 2016), quality = 95)), frame,
        )
        val still = assertNotNull(imaging.sharpness(photo, VIDEO_WIDTH, VIDEO_HEIGHT, frame))
        // Scored as before, at the whole video width.
        val enlarged = assertNotNull(imaging.sharpness(photo, VIDEO_WIDTH, VIDEO_HEIGHT, null))

        assertTrue(kept > 0, "kept $kept")
        assertFalse(CaptureFramePicker.prefersKeptFrame(stillSharpness = still, keptSharpness = kept), "still $still, kept $kept")
        assertTrue(still > enlarged, "still $still, enlarged $enlarged")
    }

    @Test
    fun `a box in the video frame is placed in the photo as it was cut`() {
        val box = NormRect(0.2, 0.4, 0.8, 0.6)
        // Sent whole: the photo is the frame.
        assertEquals(box, ClassifierImages.boxInPhoto(box, 3024, 4032, VIDEO_WIDTH, VIDEO_HEIGHT, null))

        // Cut to the frame: the box is placed in the cut, by the video frame's pixels.
        val frame = idCardWindow(393f, 852f)
        val crop = assertNotNull(StillCrop.cropRect(VIDEO_WIDTH, VIDEO_HEIGHT, frame))
        val cut = ClassifierImages.boxInPhoto(box, crop.width * 2, crop.height * 2, VIDEO_WIDTH, VIDEO_HEIGHT, frame)
        fun x(share: Double) = ((share * VIDEO_WIDTH - crop.left) / crop.width).coerceIn(0.0, 1.0)
        fun y(share: Double) = ((share * VIDEO_HEIGHT - crop.top) / crop.height).coerceIn(0.0, 1.0)
        assertEquals(NormRect(x(0.2), y(0.4), x(0.8), y(0.6)), cut)
        assertTrue(cut.top > 0.0 && cut.bottom < 1.0, "placed in the cut, not left as it was: $cut")
        assertTrue(cut != box)
    }

    @Test
    fun `a still is scored inside the given box`() {
        // Heavy print on the left half, faint print on the right.
        val image = BufferedImage(VIDEO_WIDTH, VIDEO_HEIGHT, BufferedImage.TYPE_INT_RGB)
        val left = scene(VIDEO_WIDTH, VIDEO_HEIGHT)
        for (y in 0 until VIDEO_HEIGHT) {
            for (x in 0 until VIDEO_WIDTH) {
                val p = left.getRGB(x, y)
                image.setRGB(x, y, if (x < VIDEO_WIDTH / 2 || (p and 0xFF) > 128) p else 0x909090)
            }
        }
        val photo = FileInput.Bytes(jpeg(image, quality = 95))
        val heavy = NormRect(0.05, 0.05, 0.45, 0.95)
        val faint = NormRect(0.55, 0.05, 0.95, 0.95)

        val inHeavy = assertNotNull(imaging.sharpness(photo, VIDEO_WIDTH, VIDEO_HEIGHT, null, heavy))
        val inFaint = assertNotNull(imaging.sharpness(photo, VIDEO_WIDTH, VIDEO_HEIGHT, null, faint))
        val plane = lumaOf(image)

        assertTrue(inFaint < inHeavy, "faint $inFaint, heavy $inHeavy")
        assertEquals(LumaMetrics.sharpness(plane, heavy, LumaMetrics.stride(plane, heavy)), inHeavy, inHeavy * 0.1)
    }

    @Test
    fun `a turned-over photo is upside down`() {
        val photo = syntheticPhoto(400, 300, card = PixelRect(0, 0, 80, 60))
        val turned = decode(assertNotNull(imaging.turnedOver(FileInput.Bytes(photo))))
        assertEquals(400, turned.width)
        assertEquals(300, turned.height)
        assertTrue(isRed(turned.getRGB(370, 280)), "the marker ends bottom-right")
        assertFalse(isRed(turned.getRGB(30, 20)), "and leaves the top-left")
    }

    @Test
    fun `the detect image is plain base64 jpeg`() {
        val frame = colorFrameOf(syntheticScene(1920, 2560, card = PixelRect(300, 900, 1620, 1730)), rotationDegrees = 90)
        val prepared = assertNotNull(imaging.prepare(frame, box = null))
        for (rotation in listOf(0, 180)) {
            val encoded = assertNotNull(imaging.detectImage(prepared, rotation), "rotation $rotation")
            assertTrue(encoded.startsWith("/9j/"), "rotation $rotation: ${encoded.take(16)}")
            val image = assertNotNull(ImageIO.read(Base64.Default.decode(encoded).inputStream()))
            assertTrue(max(image.width, image.height) <= ClassifierImages.DETECT_SIDE, "${image.width}x${image.height}")
        }
    }

    @Test
    fun `the prepared frame is the grown box cut upright from a sideways frame`() {
        // A 1280×960 upright scene with the card at (320, 360)–(960, 600), stored sideways.
        val scene = syntheticScene(1280, 960, card = PixelRect(320, 360, 960, 600))
        val box = NormRect(320 / 1280.0, 360 / 960.0, 960 / 1280.0, 600 / 960.0)
        for (rotation in listOf(90, 270)) {
            val prepared = assertNotNull(imaging.prepare(colorFrameOf(scene, rotation), box))
            val image = assertNotNull(ImageIO.read(prepared.jpeg.inputStream()))
            // Grown 25 % per side: 640×240 → 960×360, landscape like the card.
            assertTrue(abs(image.width - 960) <= 2 && abs(image.height - 360) <= 2, "rotation $rotation: ${image.width}x${image.height}")
            assertTrue(isRed(image.getRGB(image.width / 2, image.height / 2)), "the card is in the middle")
            assertFalse(isRed(image.getRGB(10, 10)), "with the margin around it")
        }
    }

    @Test
    fun `unreadable photos are not measured or turned`() {
        val truncated = syntheticPhoto(400, 300, card = PixelRect(0, 0, 80, 60)).copyOf(120)
        assertNull(imaging.sharpness(FileInput.Bytes(truncated), VIDEO_WIDTH, VIDEO_HEIGHT, null))
        assertNull(imaging.turnedOver(FileInput.Bytes(truncated)))
        assertNull(imaging.sharpness(FileInput.Base64("/9j/"), VIDEO_WIDTH, VIDEO_HEIGHT, null))
        assertNull(imaging.turnedOver(FileInput.Base64("/9j/")))
    }

    private companion object {
        const val VIDEO_WIDTH = 720
        const val VIDEO_HEIGHT = 960

        fun decode(input: FileInput): BufferedImage =
            assertNotNull(ImageIO.read((input as FileInput.Bytes).bytes.inputStream()))

        fun isRed(pixel: Int): Boolean =
            ((pixel shr 16) and 0xFF) > 180 && ((pixel shr 8) and 0xFF) < 80 && (pixel and 0xFF) < 80

        /**
         * The same printed-looking scene, drawn at any size: small dark marks on a
         * light page, placed the same way relative to the size (iOS `drawScene`).
         */
        fun scene(width: Int, height: Int): BufferedImage {
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Color(230, 230, 230)
            g.fillRect(0, 0, width, height)
            g.color = Color(26, 26, 26)
            var seed = 7UL
            fun next(): Double {
                seed = seed * 6_364_136_223_846_793_005UL + 1_442_695_040_888_963_407UL
                return (seed shr 33).toDouble() / (1UL shl 31).toDouble()
            }
            repeat(4000) {
                val x = next() * width
                val y = next() * height
                g.fill(Rectangle2D.Double(x, y, width * 0.008, width * 0.005))
            }
            g.dispose()
            return image
        }

        fun lumaOf(image: BufferedImage): LumaPlane {
            val bytes = ByteArray(image.width * image.height)
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val p = image.getRGB(x, y)
                    val luma = 0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)
                    bytes[y * image.width + x] = luma.roundToInt().coerceIn(0, 255).toByte()
                }
            }
            return LumaPlane(image.width, image.height, image.width, bytes)
        }

        fun jpeg(image: BufferedImage, quality: Int): ByteArray {
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            val stream = ByteArrayOutputStream()
            ImageIO.createImageOutputStream(stream).use { output ->
                writer.output = output
                val param = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality / 100f
                }
                writer.write(null, IIOImage(image, null, null), param)
            }
            writer.dispose()
            return stream.toByteArray()
        }
    }
}
