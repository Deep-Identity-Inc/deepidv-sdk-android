package com.deepidv.ui.capture.camerax

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.face.FaceCameraController
import com.deepidv.ui.capture.face.FaceFrameStream
import com.deepidv.ui.capture.face.chooseAeFpsRange
import com.deepidv.ui.capture.image.ImageProcessor
import com.deepidv.ui.capture.image.Nv21
import com.deepidv.ui.liveness.clip.ClipEncoderFactory
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import com.deepidv.ui.liveness.clip.MediaCodecClipEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The front camera for selfie and liveness, bound to a lifecycle through CameraX.
 *
 * A sibling of the document [CameraXController] rather than a mode of it. Preview,
 * a ~960x720 colour analysis stream and a ≤1920x1440 still, all 4:3. Analysis is
 * hot: the analyzer runs whether or not anyone collects [frames], so a clip keeps
 * recording through the light challenge. Frames stay in sensor orientation as
 * NV21 plus a rotation; nothing is rotated per frame.
 *
 * [lockedFrameRate] pins the auto-exposure frame rate (liveness passes 30, the
 * selfie leaves it free). The routing of frames to the clip and the stream lives
 * in [FaceFrameStream]; this class only talks to the camera. Device-verified.
 *
 * One-shot: after [stop], [start] does nothing and [captureStill] fails fast.
 */
@OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal class FaceCameraXController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val lockedFrameRate: Int? = null,
    private val clipEncoderFactory: ClipEncoderFactory = MediaCodecClipEncoder.Factory,
) : FaceCameraController {

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    // The clip's codec work. Its thread retires when idle instead of being shut
    // down: a recorder's release and finish are queued here and may still be
    // pending when stop() returns, and a shut-down executor would reject them.
    private val clipDispatcher = retiringSingleThread().asCoroutineDispatcher()

    // Still callbacks, where the JPEG is decoded, turned upright and re-encoded.
    // Kept off the analysis thread so the clip keeps its frames during the light
    // challenge, and self-retiring so a callback after stop() is never rejected.
    private val stillExecutor = retiringSingleThread()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stillIndex = AtomicInteger(STILL_INDEX_BASE)
    private val stream = FaceFrameStream { LivenessClipRecorder(clipEncoderFactory, clipDispatcher) }

    // Use cases are built in start(), on the main thread, once the provider and
    // the front camera's frame-rate ranges are known.
    private var preview: Preview? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null

    @Volatile private var analysis: ImageAnalysis? = null

    @Volatile private var imageCapture: ImageCapture? = null

    @Volatile private var camera: Camera? = null

    @Volatile private var provider: ProcessCameraProvider? = null

    override val frames: Flow<CameraFrame> = stream.frames

    /** Points the preview at [previewView]. Main thread; may come before or after [start]. */
    fun attach(previewView: PreviewView) {
        surfaceProvider = previewView.surfaceProvider
        preview?.setSurfaceProvider(previewView.surfaceProvider)
    }

    override suspend fun start() {
        if (stream.isStopped) return
        try {
            val cameraProvider = awaitProvider()
            // Remembered before binding: if the caller is cancelled while the bind
            // is in flight the binding still lands, and stop() must unbind it.
            provider = cameraProvider
            withContext(Dispatchers.Main) {
                if (stream.isStopped) return@withContext
                val fpsRange = lockedFrameRate?.let { frameRangeFor(cameraProvider, it) }
                val newPreview = buildPreview(fpsRange)
                val newAnalysis = buildAnalysis(fpsRange)
                val newCapture = buildCapture()
                newAnalysis.setAnalyzer(analysisExecutor, ::analyse)
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    newPreview,
                    newAnalysis,
                    newCapture,
                )
                preview = newPreview
                analysis = newAnalysis
                imageCapture = newCapture
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.captureFailed("Unable to start the camera.", e)
        }
    }

    override fun stop() {
        stream.stop()
        analysis?.clearAnalyzer()
        releaseLocks()
        camera = null
        val bound = provider
        provider = null
        if (bound == null) {
            analysisExecutor.shutdown()
        } else {
            // Binding is main-thread work, and stop() is called from wherever the
            // run loop happened to be. The executor goes after the unbind so no
            // frame is handed to a dead thread.
            mainHandler.post {
                bound.unbindAll()
                analysisExecutor.shutdown()
            }
        }
    }

    override fun setExposureAndWhiteBalanceLocked(locked: Boolean) {
        try {
            val control = camera?.cameraControl ?: return
            val options = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
                .build()
            // The returned future is deliberately ignored: a device that cannot
            // lock simply runs the light check unlocked.
            Camera2CameraControl.from(control).addCaptureRequestOptions(options)
        } catch (_: Throwable) {
            // Best-effort by contract: never fails the run. Not a coroutine
            // cancellation signal either, as this is not a suspend call.
        }
    }

    /**
     * Drops the AE/AWB lock on stop. The options set through Camera2CameraControl
     * stay with the camera across binds, so a run stopped mid-light-challenge would
     * otherwise leave the next session locked. Clearing removes only what this
     * control set (the two lock keys); the fps range lives in the use cases'
     * interop config and is untouched. Best-effort, like the lock itself.
     */
    private fun releaseLocks() {
        try {
            camera?.cameraControl?.let { Camera2CameraControl.from(it).clearCaptureRequestOptions() }
        } catch (_: Throwable) {
            // Unbinding follows anyway; nothing more to do.
        }
    }

    override fun startRecording() = stream.startRecording()

    override suspend fun stopRecording(): ByteArray? = stream.stopRecording()

    override suspend fun captureStill(): CameraFrame {
        val capture = imageCapture?.takeUnless { stream.isStopped }
            ?: throw DeepIDVException.captureFailed("Photo capture failed.")
        return suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                stillExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        // Everything that can throw sits inside the one guard, so the
                        // continuation is always resumed exactly once.
                        val frame = try {
                            val rotation = image.imageInfo.rotationDegrees
                            val jpeg = try {
                                image.planes[0].buffer.let { buffer ->
                                    ByteArray(buffer.remaining()).also { buffer.get(it) }
                                }
                            } finally {
                                image.close()
                            }
                            CameraFrame(
                                index = stillIndex.getAndIncrement(),
                                jpeg = ImageProcessor.normalise(jpeg, rotation),
                            )
                        } catch (e: Throwable) {
                            continuation.resumeWithException(e)
                            return
                        }
                        continuation.resume(frame)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(
                            DeepIDVException.captureFailed("Photo capture failed.", exception),
                        )
                    }
                },
            )
        }
    }

    /**
     * One analysis frame: copy it out as NV21, close the proxy, then hand the
     * copy on. The proxy is closed on every path so CameraX can deliver the
     * next frame; a frame that cannot be converted is dropped.
     */
    private fun analyse(proxy: ImageProxy) {
        val color = try {
            proxy.toColorFrame()
        } catch (_: Exception) {
            null
        } finally {
            proxy.close()
        }
        color?.let(stream::deliver)
    }

    private fun buildPreview(fpsRange: Range<Int>?): Preview =
        Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(FOUR_THREE).build())
            .apply { fpsRange?.let { Camera2Interop.Extender(this).setCaptureRequestOption(FPS_RANGE, it) } }
            .build()
            .also { built -> surfaceProvider?.let(built::setSurfaceProvider) }

    private fun buildAnalysis(fpsRange: Range<Int>?): ImageAnalysis =
        ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .setResolutionSelector(selector(ANALYSIS_SIZE))
            .apply { fpsRange?.let { Camera2Interop.Extender(this).setCaptureRequestOption(FPS_RANGE, it) } }
            .build()

    private fun buildCapture(): ImageCapture =
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)
            .setResolutionSelector(selector(STILL_SIZE))
            .build()

    /**
     * The front camera's auto-exposure range for [fps], or null to leave the
     * default. A failed characteristics read also leaves the default rather than
     * failing start().
     */
    private fun frameRangeFor(provider: ProcessCameraProvider, fps: Int): Range<Int>? = try {
        readFrameRange(provider, fps)
    } catch (_: Exception) {
        null
    }

    private fun readFrameRange(provider: ProcessCameraProvider, fps: Int): Range<Int>? {
        val info = CameraSelector.DEFAULT_FRONT_CAMERA.filter(provider.availableCameraInfos).firstOrNull()
            ?: return null
        val ranges = Camera2CameraInfo.from(info)
            .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return null
        val chosen = chooseAeFpsRange(ranges.map { it.lower..it.upper }, fps) ?: return null
        return Range(chosen.first, chosen.last)
    }

    /** Bridges the provider's future onto a coroutine without pulling in a futures library. */
    private suspend fun awaitProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { continuation ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        continuation.resume(future.get())
                    } catch (e: Throwable) {
                        continuation.resumeWithException(e)
                    }
                },
                Executor { it.run() },
            )
            continuation.invokeOnCancellation { future.cancel(false) }
        }

    private companion object {
        // Stills count from 1000, as FakeFaceCameraController's do.
        const val STILL_INDEX_BASE = 1000
        val ANALYSIS_SIZE = Size(960, 720)
        val STILL_SIZE = Size(1920, 1440)
        val FOUR_THREE: AspectRatioStrategy = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val FPS_RANGE: CaptureRequest.Key<Range<Int>> = CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE

        /** A single worker thread that exits after a few idle seconds, so it never needs shutting down. */
        fun retiringSingleThread(): ThreadPoolExecutor =
            ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }

        fun selector(target: Size): ResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(FOUR_THREE)
            .setResolutionStrategy(
                ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build()
    }
}

/**
 * Copies a YUV_420_888 analysis frame into a fresh NV21 array, in sensor
 * orientation. An odd edge row or column is cropped, since NV21 needs even sides.
 */
private fun ImageProxy.toColorFrame(): ColorFrame {
    val evenWidth = width and 1.inv()
    val evenHeight = height and 1.inv()
    val (y, u, v) = planes
    val nv21 = Nv21.fromYuv420(
        width = evenWidth,
        height = evenHeight,
        y = y.buffer,
        yRowStride = y.rowStride,
        yPixelStride = y.pixelStride,
        u = u.buffer,
        uRowStride = u.rowStride,
        uPixelStride = u.pixelStride,
        v = v.buffer,
        vRowStride = v.rowStride,
        vPixelStride = v.pixelStride,
    )
    return ColorFrame(
        width = evenWidth,
        height = evenHeight,
        rotationDegrees = imageInfo.rotationDegrees,
        nv21 = nv21,
        timestampNanos = imageInfo.timestamp,
    )
}
