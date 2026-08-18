package com.deepidv.ui.capture.camerax

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.image.ImageProcessor
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The real camera, bound to a lifecycle through CameraX.
 *
 * The only class in the SDK that knows CameraX exists. It holds three use cases:
 * a preview for the person to aim with, a low-resolution analysis stream for the
 * gates, and a full-resolution still for what actually gets uploaded.
 *
 * Analysis runs at roughly 720p rather than at sensor resolution — the gates
 * measure edges and framing, which survive the downscale, and a full-size frame
 * per tick would spend the budget on copying.
 */
internal class CameraXController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val lens: CameraSelector,
) : CameraController {

    private val analysisExecutor: Executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameIndex = AtomicInteger(0)

    // Replayed so a stop() that lands before anyone collects still closes the
    // stream that collection starts.
    private val stopSignal = MutableSharedFlow<Unit>(replay = 1)

    private val preview = Preview.Builder().build()

    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        android.util.Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                )
                .build(),
        )
        .build()

    private val imageCapture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(ImageCapture.FLASH_MODE_OFF)
        .build()

    private var provider: ProcessCameraProvider? = null

    override val frames: Flow<CameraFrame> = callbackFlow {
        analysis.setAnalyzer(analysisExecutor) { proxy ->
            try {
                trySend(CameraFrame(index = frameIndex.getAndIncrement(), luma = proxy.toLumaPlane()))
            } finally {
                proxy.close()
            }
        }
        val stopper = launch {
            stopSignal.first()
            close()
        }
        awaitClose {
            stopper.cancel()
            analysis.clearAnalyzer()
        }
    }
        // The newest frame is the only one worth having: a collector busy running
        // an endpoint call should resume on what the camera sees now, not work
        // through a backlog of what it saw a second ago.
        .conflate()

    /** Points the preview use case at [previewView]. Called when the view is created. */
    fun attach(previewView: PreviewView) {
        preview.setSurfaceProvider(previewView.surfaceProvider)
    }

    override suspend fun start() {
        try {
            val cameraProvider = awaitProvider()
            // Remembered before binding, not after: if the collector is cancelled
            // while the bind is in flight the binding still lands, and stop() has
            // to know there is something to unbind.
            provider = cameraProvider
            withContext(Dispatchers.Main) {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, lens, preview, analysis, imageCapture)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.captureFailed("Unable to start the camera.", e)
        }
    }

    override fun stop() {
        stopSignal.tryEmit(Unit)
        val bound = provider ?: return
        provider = null
        // Binding is main-thread work either way round, and stop() is called from
        // wherever the capture loop happened to be.
        mainHandler.post { bound.unbindAll() }
    }

    override suspend fun captureStill(): CameraFrame = suspendCancellableCoroutine { continuation ->
        imageCapture.takePicture(
            analysisExecutor,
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
                            index = frameIndex.getAndIncrement(),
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
}

/** Copies the Y plane out of an analysis frame and turns it the right way up. */
private fun ImageProxy.toLumaPlane(): LumaPlane {
    val plane = planes[0]
    val buffer = plane.buffer
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    return LumaPlane(
        width = width,
        height = height,
        rowStride = plane.rowStride,
        bytes = bytes,
    ).rotated(imageInfo.rotationDegrees)
}

/**
 * Rotates a plane into display orientation.
 *
 * Done here, once, rather than left for every gate to compensate for: the guide
 * rectangle is expressed in the coordinates the person sees, and measuring a
 * sideways frame against it would fail every aspect check on a portrait phone.
 */
internal fun LumaPlane.rotated(degrees: Int): LumaPlane {
    val turn = ((degrees % 360) + 360) % 360
    if (turn == 0) return this

    val rotatedWidth = if (turn == 180) width else height
    val rotatedHeight = if (turn == 180) height else width
    val rotated = ByteArray(rotatedWidth * rotatedHeight)

    for (y in 0 until height) {
        for (x in 0 until width) {
            val value = bytes[y * rowStride + x]
            val targetX: Int
            val targetY: Int
            when (turn) {
                90 -> {
                    targetX = height - 1 - y
                    targetY = x
                }

                180 -> {
                    targetX = width - 1 - x
                    targetY = height - 1 - y
                }

                else -> {
                    targetX = y
                    targetY = width - 1 - x
                }
            }
            rotated[targetY * rotatedWidth + targetX] = value
        }
    }
    return LumaPlane(rotatedWidth, rotatedHeight, rotatedWidth, rotated)
}
