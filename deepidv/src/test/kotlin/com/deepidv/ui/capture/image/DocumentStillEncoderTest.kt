package com.deepidv.ui.capture.image

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.document.GuideRect
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Ports of the encoding tests (6–8) of DocumentStillCropTests.swift, plus the
// stored-rotation cases Android adds: a camera hands its JPEG over as stored,
// with the turn that stands it upright alongside (iOS reads it from EXIF).
class DocumentStillEncoderTest {

    private val encoder = DocumentStillEncoder(ImageIoCodec())

    private fun decoded(input: FileInput): BufferedImage {
        val bytes = assertNotNull(input as? FileInput.Bytes, "expected JPEG data").bytes
        return assertNotNull(ImageIO.read(bytes.inputStream()))
    }

    /** iOS's camera photo: a card in front of a room, with a "face" at the right edge. */
    private fun cardPhoto(rotation: Int = 0): ByteArray = syntheticPhoto(
        2016, 1512, card = PixelRect(500, 450, 1500, 1080), face = PixelRect(1790, 100, 2010, 420), rotation = rotation,
    )

    // iOS: theUploadIsTheFrameTheRightWayUpWithoutTheFaceBesideIt
    @Test
    fun `the upload is the frame the right way up without the face beside it`() {
        val frame = idCardWindow(1194f, 834f)
        val image = decoded(encoder.encode(CameraFrame(0, jpeg = cardPhoto()), frame))
        val crop = assertNotNull(StillCrop.cropRect(2016, 1512, frame))
        // The frame's own pixels: not enlarged, not turned.
        assertEquals(crop.width to crop.height, image.width to image.height)
        assertTrue(image.width > image.height)
        // The "face" at the photo's right edge is outside the cut.
        assertTrue(crop.right < 1790)
        assertFalse(image.containsBlue())
    }

    // iOS: withoutTheFrameThePhotoIsSentAsTaken
    @Test
    fun `without the frame the photo is sent as taken`() {
        val original = cardPhoto()
        val input = encoder.encode(CameraFrame(0, jpeg = original), window = null)
        assertContentEquals(original, assertNotNull(input as? FileInput.Bytes).bytes)
    }

    // iOS: aPortraitScreensPhotoIsTurnedUprightBeforeTheCut
    @Test
    fun `a portrait screen's photo is turned upright before the cut`() {
        // Stored as the sensor sees it: landscape pixels to be turned 90° clockwise.
        val sensorSide = syntheticPhoto(1512, 2016, card = PixelRect(300, 700, 1212, 1275), rotation = 90)
        assertEquals(2016 to 1512, ImageIoCodec().jpegSize(sensorSide))
        val frame = idCardWindow(834f, 1194f)
        val image = decoded(encoder.encode(CameraFrame(0, jpeg = sensorSide, jpegRotation = 90), frame))
        // Cut from the upright 1512 x 2016 photo, not sent whole, and a card's shape.
        val crop = assertNotNull(StillCrop.cropRect(1512, 2016, frame))
        assertEquals(crop.width to crop.height, image.width to image.height)
        assertTrue(image.width > image.height)
        assertTrue(image.width < 1512)
    }

    // Review focus: phones hand the still over sideways.
    @Test
    fun `every stored rotation uploads the same upright crop`() {
        val window = GuideRect(0.1f, 0.3f, 0.9f, 0.6f, viewAspect = 0.75f)
        val outputs = listOf(0, 90, 180, 270).map { rotation ->
            val jpeg = syntheticPhoto(
                3000, 4000, card = PixelRect(450, 1300, 2550, 2300), face = PixelRect(100, 300, 700, 900), rotation = rotation,
            )
            val out = DocumentStillEncoder(ImageIoCodec()).encode(CameraFrame(0, jpeg = jpeg, jpegRotation = rotation), window)
            ImageIO.read((out as FileInput.Bytes).bytes.inputStream())
        }
        outputs.forEach { assertEquals(outputs[0].width, it.width); assertEquals(outputs[0].height, it.height) }
        outputs.forEach { assertTrue(it.width > it.height); assertFalse(it.containsBlue()) } // upright, face excluded
        // Exactly the same cut: the card covers the same points of every upload.
        fun cardAt(image: BufferedImage): List<Boolean> = (0 until 10).flatMap { row ->
            (0 until 10).map { column ->
                val p = image.getRGB(image.width * (2 * column + 1) / 20, image.height * (2 * row + 1) / 20)
                (p shr 16 and 0xFF) > 180 && (p and 0xFF) < 80
            }
        }
        val card = cardAt(outputs[0])
        assertTrue(card.any { it } && card.any { !it })
        outputs.forEachIndexed { i, image -> assertEquals(card, cardAt(image), "rotation ${i * 90}") }
    }

    @Test
    fun `a turned photo without the frame is sent whole and upright`() {
        val sensorSide = syntheticPhoto(1512, 2016, card = PixelRect(300, 700, 1212, 1275), rotation = 270)
        val image = decoded(encoder.encode(CameraFrame(0, jpeg = sensorSide, jpegRotation = 270), window = null))
        assertEquals(1512 to 2016, image.width to image.height)
        val middle = image.getRGB(756, 1000)
        assertTrue((middle shr 16 and 0xFF) > 180, "the card is where the upright scene has it")
    }

    @Test
    fun `a photo turned differently from the screen is sent whole`() {
        // A landscape tablet whose camera still came out portrait: no cut, just upright.
        val portrait = syntheticPhoto(1512, 2016, card = PixelRect(300, 700, 1212, 1275), rotation = 90)
        val image = decoded(encoder.encode(CameraFrame(0, jpeg = portrait, jpegRotation = 90), idCardWindow(1194f, 834f)))
        assertEquals(1512 to 2016, image.width to image.height)
    }

    @Test
    fun `a kept colour frame is cut to the frame and turned upright`() {
        val upright = syntheticScene(720, 960, card = PixelRect(100, 380, 620, 600), face = PixelRect(20, 40, 200, 220))
        val frame = idCardWindow(393f, 852f)
        val image = decoded(encoder.encode(CameraFrame(0, color = colorFrameOf(upright, 90)), frame))
        val crop = assertNotNull(StillCrop.cropRect(720, 960, frame))
        assertEquals(crop.width to crop.height, image.width to image.height)
        assertTrue(image.width > image.height)
        assertFalse(image.containsBlue())
    }

    @Test
    fun `a codec that cannot encode is a capture failure`() {
        val failing = object : ImageCodec {
            override fun jpegSize(jpeg: ByteArray): Pair<Int, Int>? = 2016 to 1512
            override fun transcode(jpeg: ByteArray, storedCrop: PixelRect?, rotation: Int, maxDimension: Int, quality: Int): ByteArray? = null
            override fun encodeColor(frame: ColorFrame, storedCrop: PixelRect?, extraRotation: Int, maxDimension: Int, quality: Int): ByteArray? = null
            override fun lumaOf(jpeg: ByteArray, rotation: Int, targetWidth: Int): LumaPlane? = null
        }
        val error = assertFailsWith<DeepIDVException> {
            DocumentStillEncoder(failing).encode(CameraFrame(0, jpeg = byteArrayOf(1, 2, 3)), idCardWindow(1194f, 834f))
        }
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
        assertEquals("Unable to encode the captured image.", error.message)
    }

    @Test
    fun `the still is sent at 12 MP and close to the camera's own quality`() {
        val calls = mutableListOf<Pair<Int, Int>>()
        val recording = object : ImageCodec by ImageIoCodec() {
            override fun transcode(jpeg: ByteArray, storedCrop: PixelRect?, rotation: Int, maxDimension: Int, quality: Int): ByteArray? {
                calls += maxDimension to quality
                return byteArrayOf(9)
            }
        }
        DocumentStillEncoder(recording).encode(CameraFrame(0, jpeg = cardPhoto()), idCardWindow(1194f, 834f))
        DocumentStillEncoder(recording).encode(CameraFrame(0, jpeg = cardPhoto(90), jpegRotation = 90), window = null)
        assertEquals(listOf(4032 to 92, 4032 to 92), calls)
    }

    // Final review M3: the last resort (no still, no colour frame on this side) is
    // the upright grey analysis frame, cut to the frame like every other photo.
    @Test
    fun `a grey analysis frame is cut to the frame and kept upright`() {
        val window = idCardWindow(1194f, 834f)
        val crop = assertNotNull(StillCrop.cropRect(640, 480, window))
        // A dark room, a mid-grey card filling the frame with a black mark at its
        // top left, and a bright "face" at the right edge, outside the frame.
        val card = PixelRect(crop.left + 20, crop.top + 20, crop.right - 20, crop.bottom - 20)
        val mark = PixelRect(card.left, card.top, card.left + card.width / 4, card.top + card.height / 4)
        val face = PixelRect(crop.right + 4, 40, 640, 200)
        val bytes = ByteArray(640 * 480) { i ->
            val x = i % 640
            val y = i / 640
            when {
                mark.contains(x, y) -> 0
                card.contains(x, y) -> 160
                face.contains(x, y) -> 250
                else -> 60
            }.toByte()
        }
        val image = decoded(encoder.encode(CameraFrame(0, luma = LumaPlane(640, 480, 640, bytes)), window))

        // The frame's pixels (to an even size, as NV21 needs), not the whole view.
        assertTrue(abs(image.width - crop.width) <= 1 && abs(image.height - crop.height) <= 1, "${image.width}x${image.height}")
        assertTrue(image.width > image.height)
        var brightest = 0
        var darkX = 0L
        var darkY = 0L
        var dark = 0L
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val luma = image.getRGB(x, y) and 0xFF
                brightest = maxOf(brightest, luma)
                if (luma < 30) {
                    darkX += x
                    darkY += y
                    dark += 1
                }
            }
        }
        assertTrue(brightest < 220, "the face beside the frame is cut away (brightest $brightest)")
        assertTrue(dark > 0 && darkX / dark < image.width / 2 && darkY / dark < image.height / 2, "the mark stays top left")
    }

    @Test
    fun `a frame with no image is a capture failure`() {
        val error = assertFailsWith<DeepIDVException> { encoder.encode(CameraFrame(0), window = null) }
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
    }
}

private fun PixelRect.contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
