package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.classifier.ClassifierAvailability
import com.deepidv.ui.capture.document.classifier.CodecClassifierImaging
import com.deepidv.ui.capture.document.classifier.DocumentClassifierScanner
import com.deepidv.ui.capture.document.classifier.ScriptedDetector
import com.deepidv.ui.capture.image.DocumentStillEncoder
import com.deepidv.ui.capture.image.ImageIoCodec
import com.deepidv.ui.capture.image.PixelRect
import com.deepidv.ui.capture.image.StillCrop
import com.deepidv.ui.capture.image.colorFrameOf
import com.deepidv.ui.capture.image.idCardWindow
import com.deepidv.ui.capture.image.rotated
import com.deepidv.ui.capture.image.syntheticScene
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// Final review I3: the real classifier stack run together — DocumentCaptureModel,
// DocumentClassifierScanner, CodecClassifierImaging and DocumentStillEncoder over
// ImageIoCodec — with real colour frames and stills, scripted classifier answers
// and virtual time. Only the per-frame reading (synthetic) and the network are fakes.
//
// The phone is held as phones hand frames over: the colour frames and the still
// are stored sideways (rotation 90) and stood upright by the pipeline, under a
// portrait screen's capture frame.
class ClassifierIntegrationTest {

    /** The portrait screen's capture frame. */
    private val window = idCardWindow(SCREEN_WIDTH, SCREEN_HEIGHT)

    /** Where the frame falls in the upright video frame and in the upright still. */
    private val videoCrop = assertNotNull(StillCrop.cropRect(VIDEO_WIDTH, VIDEO_HEIGHT, window))
    private val stillCrop = assertNotNull(StillCrop.cropRect(STILL_WIDTH, STILL_HEIGHT, window))

    private class Spy {
        val completed = mutableListOf<Pair<FileInput, FileInput?>>()
        val reports = mutableListOf<FrontCaptureReport>()
        var failure: DeepIDVException? = null
    }

    private fun TestScope.capture(
        captureMode: CaptureMode,
        camera: ScriptedCamera,
        detector: ScriptedDetector,
        spy: Spy,
    ): DocumentCaptureModel<Unit> {
        // One clock for both, as in production (MonotonicSeconds): the model passes
        // its readings to the scanner as `now`, and the scanner paces its calls and
        // times its kept frames against its own.
        val clock = { testScheduler.currentTime / 1000.0 }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-integration",
            detector = detector,
            imaging = CodecClassifierImaging(ImageIoCodec()),
            availability = ClassifierAvailability(),
            scope = this,
            clock = clock,
        )
        return DocumentCaptureModel<Unit>(
            documentType = DocumentType.DRIVERS_LICENSE,
            captureMode = captureMode,
            controller = camera,
            evaluator = SyntheticDocumentEvaluator(),
            encoder = DocumentStillEncoder(ImageIoCodec()),
            tunables = DocumentCaptureTunables(
                stabilityFrameCount = 2,
                holdStillDuration = Duration.ZERO,
                sideCapturedDisplay = Duration.ZERO,
                doneDisplay = Duration.ZERO,
                classifierHoldDuration = Duration.ZERO,
                steadyCaptureDuration = Duration.ZERO,
            ),
            classifier = scanner,
            onFrontCaptured = { spy.reports += it },
            timeSource = testScheduler.timeSource,
            clock = clock,
            scope = this,
            complete = { front, back, _ -> spy.completed += front to back },
            onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
        ).also { it.updateGuide(window) }
    }

    @Test
    fun `when the classifier says go a sharper kept frame becomes the front a two sided card uploads`() = runTest {
        val video = colorFrameOf(scene(VIDEO_WIDTH, VIDEO_HEIGHT, videoCrop, upsideDown = false), rotationDegrees = 90)
        val still = stillOf(upsideDown = false)
        // Kept frames score far above anything the still can: the swap is certain.
        val sharp = card(sharpness = 1e9)
        val frames = List(12) { sharp } + listOf(null) + List(4) { sharp }
        val camera = ScriptedCamera(frames.mapIndexed { index, quality -> analysisFrame(index, quality, video) }, still)
        val detector = ScriptedDetector(named("ca_on_dl", 0.8))
        val spy = Spy()

        val model = capture(CaptureMode.FRONT_AND_BACK, camera, detector, spy)
        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        val (front, back) = assertNotNull(spy.completed.singleOrNull())
        val report = assertNotNull(spy.reports.singleOrNull())
        assertEquals("ca_on_dl", report.classification?.documentType, "the front was typed")

        // The front is a kept video frame (cut to the frame at video size), not the still.
        val frontImage = decode(front)
        assertEquals(videoCrop.width to videoCrop.height, frontImage.width to frontImage.height)
        // The back, never classified, is the still cut to the same frame.
        val backImage = decode(assertNotNull(back))
        assertEquals(stillCrop.width to stillCrop.height, backImage.width to backImage.height)
        // Kept frames and the still are cut to one frame: the same shape, either way.
        assertTrue(
            abs(aspect(frontImage) - aspect(backImage)) < 0.02,
            "front ${frontImage.width}x${frontImage.height}, back ${backImage.width}x${backImage.height}",
        )
        assertTrue(frontImage.width > frontImage.height, "upright and card-shaped")
        assertEquals(2, camera.stills, "one still per side")
    }

    @Test
    fun `a card held upside down is turned before the photo is handed on`() = runTest {
        // The card is upside down in every frame and in the still: its blue mark,
        // top left on the real card, is at the bottom right.
        val video = colorFrameOf(scene(VIDEO_WIDTH, VIDEO_HEIGHT, videoCrop, upsideDown = true), rotationDegrees = 90)
        val still = stillOf(upsideDown = true)
        val camera = ScriptedCamera(List(40) { analysisFrame(it, card(sharpness = 300.0), video) }, still)
        // The classifier recognises the card only the right way up, as the real one would.
        val detector = ScriptedDetector { request, _ ->
            if (markTopLeft(decodeBase64(request))) named("ca_on_dl", 0.9) else named("us_tx_dl", 0.3)
        }
        val spy = Spy()

        val model = capture(CaptureMode.FRONT_ONLY, camera, detector, spy)
        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        val classification = assertNotNull(spy.reports.singleOrNull()?.classification)
        assertEquals("ca_on_dl", classification.documentType)
        assertEquals(180, classification.captureRotation)
        assertTrue(detector.requests.any { it.frame == null }, "the wrong way was found by a probe")

        val (front, _) = assertNotNull(spy.completed.singleOrNull())
        val image = decode(front)
        assertTrue(markTopLeft(image), "the photo handed on is the right way up")
        assertTrue(image.width > image.height)
    }

    // MARK: Fixtures

    /** An analysis frame: [quality] (none in view when null) and the colour copy. */
    private fun analysisFrame(index: Int, quality: CaptureQuality?, color: ColorFrame) = CameraFrame(
        index = index,
        syntheticQuality = quality ?: CaptureQuality(documentDetected = false),
        color = color,
    )

    /** The still, stored sideways as the camera hands it over. */
    private fun stillOf(upsideDown: Boolean): CameraFrame {
        val upright = scene(STILL_WIDTH, STILL_HEIGHT, stillCrop, upsideDown)
        val bytes = ByteArrayOutputStream().also { check(ImageIO.write(rotated(upright, -90), "jpeg", it)) }.toByteArray()
        return CameraFrame(index = 99, jpeg = bytes, jpegRotation = 90)
    }

    private fun card(sharpness: Double) = CaptureQuality(
        documentDetected = true,
        fillRatio = 0.72,
        aspectRatio = 1.586,
        sharpness = sharpness,
        glareRatio = 0.0,
    )

    private fun decode(input: FileInput): BufferedImage =
        assertNotNull(ImageIO.read(assertNotNull(input as? FileInput.Bytes).bytes.inputStream()))

    private fun decodeBase64(request: DetectRequest): BufferedImage =
        assertNotNull(ImageIO.read(Base64.Default.decode(request.imageB64).inputStream()))

    private fun aspect(image: BufferedImage): Double = image.width.toDouble() / image.height

    private companion object {
        const val SCREEN_WIDTH = 834f
        const val SCREEN_HEIGHT = 1194f
        const val VIDEO_WIDTH = 480
        const val VIDEO_HEIGHT = 640
        const val STILL_WIDTH = 1512
        const val STILL_HEIGHT = 2016

        /**
         * An upright scene with a red card filling most of [crop] and a blue mark
         * in the card's top-left corner — or, [upsideDown], its bottom-right.
         */
        fun scene(width: Int, height: Int, crop: PixelRect, upsideDown: Boolean): BufferedImage {
            val insetX = crop.width / 10
            val insetY = crop.height / 10
            val card = PixelRect(crop.left + insetX, crop.top + insetY, crop.right - insetX, crop.bottom - insetY)
            val markWidth = card.width / 4
            val markHeight = card.height / 4
            val mark = if (upsideDown) {
                PixelRect(card.right - markWidth, card.bottom - markHeight, card.right, card.bottom)
            } else {
                PixelRect(card.left, card.top, card.left + markWidth, card.top + markHeight)
            }
            return syntheticScene(width, height, card, face = mark)
        }

        /** Whether the blue mark sits in the image's top-left quarter. */
        fun markTopLeft(image: BufferedImage): Boolean {
            var sumX = 0L
            var sumY = 0L
            var count = 0L
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val p = image.getRGB(x, y)
                    if ((p and 0xFF) > 180 && ((p shr 16) and 0xFF) < 80 && ((p shr 8) and 0xFF) < 80) {
                        sumX += x
                        sumY += y
                        count += 1
                    }
                }
            }
            if (count == 0L) return false
            return sumX.toDouble() / count < image.width / 2.0 && sumY.toDouble() / count < image.height / 2.0
        }

        fun named(id: String, confidence: Double): DetectResponse = DetectResponse.Answer(
            DetectAnswer(
                present = true,
                box = DetectAnswer.Box(listOf(1.0, 2.0, 3.0, 4.0)),
                documentType = DetectAnswer.DocumentTypeGuess(
                    id = if (confidence >= 0.502) id else null,
                    confidence = confidence,
                    top3 = listOf(DetectAnswer.Candidate(id, confidence), DetectAnswer.Candidate("ca_ab_id", 0.04)),
                ),
                modelVersion = "m-test",
            ),
        )
    }
}

/** Replays [scripted] analysis frames 250 ms apart; every shutter press returns [still]. */
private class ScriptedCamera(
    private val scripted: List<CameraFrame>,
    private val still: CameraFrame,
    private val interval: Duration = 250.milliseconds,
) : CameraController {
    var stills = 0
        private set

    override val frames: Flow<CameraFrame> = flow {
        for (frame in scripted) {
            delay(interval)
            emit(frame)
        }
    }

    override suspend fun start() = Unit

    override fun stop() = Unit

    override suspend fun captureStill(): CameraFrame {
        stills += 1
        return still
    }
}
