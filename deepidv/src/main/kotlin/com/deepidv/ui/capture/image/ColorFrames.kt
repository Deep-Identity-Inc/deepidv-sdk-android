package com.deepidv.ui.capture.image

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.os.Build
import androidx.camera.core.ImageProxy
import com.deepidv.ui.capture.ColorFrame
import java.nio.ByteBuffer

/** One YUV_420_888 plane, reduced to what [Nv21.fromYuv420] reads. */
internal class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/**
 * Copies strided YUV_420_888 planes into an owned NV21 [ColorFrame], in sensor
 * orientation. An odd edge row or column is cropped, since NV21 needs even
 * sides; null when nothing is left.
 */
internal fun yuv420ColorFrame(
    width: Int,
    height: Int,
    y: YuvPlane,
    u: YuvPlane,
    v: YuvPlane,
    rotationDegrees: Int,
    timestampNanos: Long,
): ColorFrame? {
    val evenWidth = width and 1.inv()
    val evenHeight = height and 1.inv()
    if (evenWidth <= 0 || evenHeight <= 0) return null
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
    return ColorFrame(evenWidth, evenHeight, rotationDegrees, nv21, timestampNanos)
}

/**
 * Copies a YUV_420_888 [Image] into an owned [ColorFrame]; null for any other
 * format or an image too small to hold a frame. Once this returns, the image
 * may be closed.
 */
internal fun Image.toColorFrame(rotationDegrees: Int): ColorFrame? {
    if (format != ImageFormat.YUV_420_888) return null
    val (y, u, v) = planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
    return yuv420ColorFrame(width, height, y, u, v, rotationDegrees, timestamp)
}

/**
 * Copies a YUV_420_888 CameraX analysis frame into an owned [ColorFrame] at
 * its `rotationDegrees` and sensor timestamp. Once this returns, the proxy may
 * be closed.
 */
internal fun ImageProxy.toColorFrame(): ColorFrame? {
    val (y, u, v) = planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
    return yuv420ColorFrame(width, height, y, u, v, imageInfo.rotationDegrees, imageInfo.timestamp)
}

/**
 * Converts a [Bitmap] to an owned NV21 [ColorFrame] at [rotationDegrees]. An
 * odd edge is cropped; a `HARDWARE` bitmap, whose pixels cannot be read
 * directly, is copied to software first. Null when too small or uncopyable.
 */
internal fun Bitmap.toColorFrame(rotationDegrees: Int = 0): ColorFrame? {
    val evenWidth = width and 1.inv()
    val evenHeight = height and 1.inv()
    if (evenWidth <= 0 || evenHeight <= 0) return null
    val hardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && config == Bitmap.Config.HARDWARE
    val readable = if (hardware) copy(Bitmap.Config.ARGB_8888, false) ?: return null else this
    try {
        val pixels = IntArray(evenWidth * evenHeight)
        readable.getPixels(pixels, 0, evenWidth, 0, 0, evenWidth, evenHeight)
        val nv21 = Nv21.fromArgb(pixels, evenWidth, evenHeight)
        return ColorFrame(evenWidth, evenHeight, rotationDegrees, nv21, timestampNanos = 0L)
    } finally {
        if (readable !== this) readable.recycle()
    }
}
