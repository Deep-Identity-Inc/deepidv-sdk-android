package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.selfie.FaceFrameEvaluator
import com.deepidv.ui.capture.selfie.FaceQuality
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.Closeable
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The one place ML Kit face detectors are configured.
 *
 * Framing only: the fast mode, no landmarks, contours, classification or
 * tracking, and faces smaller than 15% of the frame are ignored.
 */
internal object FaceDetectors {

    fun options(): FaceDetectorOptions = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
        .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        // Tracking stays off: enableTracking() is never called.
        .setMinFaceSize(0.15f)
        .build()

    fun newDetector(): FaceDetector = FaceDetection.getClient(options())

    /** A process-wide detector for one-off reads; created on first use. */
    val shared: FaceDetector by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { newDetector() }
}

/**
 * Measures the face in a colour frame with ML Kit's bundled model.
 *
 * Synchronous, as on iOS: [quality] blocks on the detector for up to [timeout].
 * It must therefore run on the analysis context (`Dispatchers.Default`), never on
 * Main — `Tasks.await` refuses the main thread, which would read as no face.
 *
 * The geometry lives in [faceQuality]; this class only turns pixels into boxes.
 */
internal class MlKitFaceFrameEvaluator(
    private val detector: FaceDetector = FaceDetectors.newDetector(),
    private val timeout: Duration = 2.seconds,
) : FaceFrameEvaluator, Closeable {

    override fun quality(frame: CameraFrame): FaceQuality {
        frame.syntheticFace?.let { return it }
        val color = frame.color ?: return NO_FACE
        return try {
            val image = InputImage.fromByteArray(
                color.nv21,
                color.width,
                color.height,
                color.rotationDegrees,
                InputImage.IMAGE_FORMAT_NV21,
            )
            val faces = Tasks.await(
                detector.process(image),
                timeout.inWholeMilliseconds,
                TimeUnit.MILLISECONDS,
            )
            val boxes = faces.map { face ->
                val r = face.boundingBox
                FaceBox(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
            }
            faceQuality(boxes, color.width, color.height, color.rotationDegrees)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            NO_FACE
        } catch (e: Exception) {
            // Timeout, detector failure, or a malformed frame: no reading.
            NO_FACE
        }
    }

    override fun close() {
        detector.close()
    }

    private companion object {
        val NO_FACE = FaceQuality(faceCount = 0)
    }
}
