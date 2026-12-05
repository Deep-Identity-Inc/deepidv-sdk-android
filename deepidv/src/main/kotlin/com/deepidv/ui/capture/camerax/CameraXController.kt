package com.deepidv.ui.capture.camerax

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalMirrorMode
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.deepidv.DeepIDVException
import com.deepidv.DocumentCamera
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.image.ImageProcessor
import com.deepidv.ui.capture.image.PhotoSize
import com.deepidv.ui.capture.image.toColorFrame
import com.deepidv.ui.capture.retiringSingleThread
import java.lang.ref.WeakReference
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The real camera, bound to a lifecycle through CameraX.
 *
 * It holds three use cases: a preview for the person to aim with, a
 * low-resolution analysis stream for the gates, and a full-resolution still for
 * what actually gets uploaded.
 *
 * Without [document] it opens [lens] with its original setup: analysis at
 * roughly 720p (the gates measure edges and framing, which survive the
 * downscale) and a still normalised upright here. With [document] the lens
 * comes from [DocumentCameraSetup.camera] (the other lens when the device lacks
 * it, see [lensFor]), everything is 4:3, the still is the largest of at most
 * 12 MP and is handed over as captured (bytes plus [CameraFrame.jpegRotation],
 * never decoded here), at most one analysis frame per
 * [DocumentCameraSetup.colourEvery] also carries a [ColorFrame], and a front
 * preview shows the scene unmirrored. Device-verified only; the decisions are
 * pure functions in DocumentCameraSetup.kt.
 *
 * One-shot: after [stop], [start] does nothing and [captureStill] fails fast.
 */
@OptIn(markerClass = [ExperimentalMirrorMode::class])
internal class CameraXController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val lens: CameraSelector = CameraSelector.DEFAULT_BACK_CAMERA,
    private val document: DocumentCameraSetup? = null,
) : CameraController {

    // Retires when idle, so the thread does not outlive the screen (nothing
    // ever shuts it down) and a frame landing after stop() is never rejected.
    private val analysisExecutor: Executor = retiringSingleThread("deepidv-analysis")

    // Document still callbacks only copy bytes, but they are kept off the
    // analysis thread, and the thread retires when idle so a callback landing
    // after stop() is never rejected.
    private val stillExecutor: Executor =
        if (document == null) analysisExecutor else retiringSingleThread("deepidv-still")

    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameIndex = AtomicInteger(0)

    // Replayed so a stop() that lands before anyone collects still closes the
    // stream that collection starts.
    private val stopSignal = MutableSharedFlow<Unit>(replay = 1)

    @Volatile private var stopped = false

    // Read and written on the analysis thread only.
    private var lastColourNanos: Long? = null

    // Main thread only. Weak, so a controller outliving its view never holds it.
    private var attachedView: WeakReference<PreviewView>? = null

    private val lensState = MutableStateFlow<Lens?>(null)

    /** The lens the document camera opened, once [start] has bound it; always null without [document]. */
    val activeLens: StateFlow<Lens?> = lensState.asStateFlow()

    private val preview = if (document == null) {
        Preview.Builder().build()
    } else {
        Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(FOUR_THREE).build())
            .setMirrorMode(MirrorMode.MIRROR_MODE_OFF)
            .build()
    }

    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setResolutionSelector(
            if (document == null) {
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
            } else {
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(FOUR_THREE)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            document.analysisSize,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
            },
        )
        .build()

    private val imageCapture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(ImageCapture.FLASH_MODE_OFF)
        .apply { if (document != null) setResolutionSelector(stillSelector(document.maxStillPixels)) }
        .build()

    @Volatile private var provider: ProcessCameraProvider? = null

    override val frames: Flow<CameraFrame> = callbackFlow {
        analysis.setAnalyzer(analysisExecutor) { proxy ->
            try {
                trySend(
                    CameraFrame(
                        index = frameIndex.getAndIncrement(),
                        luma = proxy.toLumaPlane(),
                        color = colourCopy(proxy),
                    ),
                )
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

    /** Points the preview use case at [previewView]. Called on the main thread when the view is created. */
    fun attach(previewView: PreviewView) {
        preview.setSurfaceProvider(previewView.surfaceProvider)
        if (document != null) {
            attachedView = WeakReference(previewView)
            unmirrorPreviewIfNeeded()
        }
    }

    override suspend fun start() {
        if (stopped) return
        try {
            val cameraProvider = awaitProvider()
            // Remembered before binding, not after: if the collector is cancelled
            // while the bind is in flight the binding still lands, and stop() has
            // to know there is something to unbind.
            provider = cameraProvider
            withContext(Dispatchers.Main) {
                // A stop() that ran while the provider was loading wins.
                if (stopped) return@withContext
                val chosen = document?.let { lensFor(it, cameraProvider) }
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, chosen?.selector ?: lens, preview, analysis, imageCapture)
                if (chosen != null) {
                    lensState.value = chosen
                    unmirrorPreviewIfNeeded()
                    Log.i(LOG_TAG, "Document camera bound: lens $chosen, still ${imageCapture.resolutionInfo?.resolution}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepIDVException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.captureFailed("Unable to start the camera.", e)
        }
    }

    override fun stop() {
        stopped = true
        stopSignal.tryEmit(Unit)
        val bound = provider ?: return
        provider = null
        // Binding is main-thread work either way round, and stop() is called from
        // wherever the capture loop happened to be. Only this controller's own use
        // cases are unbound: a late stop must never take down a camera another
        // screen (the selfie after a document) has bound since.
        mainHandler.post { bound.unbind(preview, analysis, imageCapture) }
    }

    override suspend fun captureStill(): CameraFrame {
        if (stopped) throw DeepIDVException.captureFailed("Photo capture failed.")
        return suspendCancellableCoroutine { continuation ->
            imageCapture.takePicture(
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
                            if (document == null) {
                                CameraFrame(
                                    index = frameIndex.getAndIncrement(),
                                    jpeg = ImageProcessor.normalise(jpeg, rotation),
                                )
                            } else {
                                // As captured: the still encoder crops and turns it
                                // upright off this thread, in one decode.
                                CameraFrame(index = frameIndex.getAndIncrement(), jpeg = jpeg, jpegRotation = rotation)
                            }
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
     * A colour copy of [proxy] when the document camera is due one, else null.
     * A frame that cannot be converted carries none and the next one tries again.
     */
    private fun colourCopy(proxy: ImageProxy): ColorFrame? {
        val setup = document ?: return null
        val now = System.nanoTime()
        if (!colourDue(lastColourNanos, now, setup.colourEvery)) return null
        val color = try {
            proxy.toColorFrame()
        } catch (_: Exception) {
            null
        }
        if (color != null) lastColourNanos = now
        return color
    }

    /**
     * Picks the document lens (the other one when the requested side is
     * missing, logged), or fails when the device has no camera at all.
     */
    private fun lensFor(setup: DocumentCameraSetup, provider: ProcessCameraProvider): Lens {
        val chosen = lensFor(
            setup.camera,
            hasFront = provider.hasCameraSafely(CameraSelector.DEFAULT_FRONT_CAMERA),
            hasBack = provider.hasCameraSafely(CameraSelector.DEFAULT_BACK_CAMERA),
        ) ?: throw DeepIDVException.captureFailed("Unable to open the camera.")
        val requested = if (setup.camera == DocumentCamera.FRONT) Lens.FRONT else Lens.BACK
        if (chosen != requested) Log.w(LOG_TAG, "No $requested camera on this device; opening the $chosen camera.")
        return chosen
    }

    /** Flips the attached preview by hand where the front camera's MIRROR_MODE_OFF does not reach it. Main thread. */
    private fun unmirrorPreviewIfNeeded() {
        val view = attachedView?.get() ?: return
        val chosen = lensState.value ?: return
        if (previewNeedsManualUnmirror(chosen, Build.VERSION.SDK_INT)) view.scaleX = -1f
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
        const val LOG_TAG = "DeepIDV"
        val FOUR_THREE: AspectRatioStrategy = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        /** 4:3, the largest size of at most [maxPixels] (the filter and [PhotoSize.largest] agree). */
        fun stillSelector(maxPixels: Int): ResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(FOUR_THREE)
            .setResolutionFilter { sizes, _ ->
                PhotoSize.largestFirst(sizes.map { it.width to it.height }, maxPixels)
                    .map { (width, height) -> Size(width, height) }
            }
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
    }
}

private val Lens.selector: CameraSelector
    get() = if (this == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

/** Whether the device has a camera matching [selector]; false when CameraX cannot tell. */
private fun ProcessCameraProvider.hasCameraSafely(selector: CameraSelector): Boolean = try {
    hasCamera(selector)
} catch (_: Exception) {
    false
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
