package com.deepidv.ui.capture.image

import java.nio.ByteBuffer

/**
 * NV21 conversions as plain byte arithmetic, so they run on a JVM with no Android types.
 *
 * NV21 is a full-resolution Y plane followed by interleaved V,U pairs at half
 * resolution. Camera planes arrive with arbitrary row and pixel strides; these
 * helpers read and write buffers by absolute index, so a buffer's position and
 * limit never matter.
 */
internal object Nv21 {

    /** Byte length of an NV21 image. Both dimensions must be even. */
    fun size(width: Int, height: Int): Int {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0)
        return width * height + 2 * (width / 2) * (height / 2)
    }

    /** Packs strided YUV_420_888 planes into a tightly packed NV21 array. */
    fun fromYuv420(
        width: Int,
        height: Int,
        y: ByteBuffer,
        yRowStride: Int,
        yPixelStride: Int,
        u: ByteBuffer,
        uRowStride: Int,
        uPixelStride: Int,
        v: ByteBuffer,
        vRowStride: Int,
        vPixelStride: Int,
    ): ByteArray {
        val out = ByteArray(size(width, height))
        var o = 0
        for (row in 0 until height) {
            val base = row * yRowStride
            for (col in 0 until width) out[o++] = y.get(base + col * yPixelStride)
        }
        for (row in 0 until height / 2) {
            for (col in 0 until width / 2) {
                out[o++] = v.get(row * vRowStride + col * vPixelStride)
                out[o++] = u.get(row * uRowStride + col * uPixelStride)
            }
        }
        return out
    }

    /** The inverse of [fromYuv420]: scatters [nv21] into strided planes, touching only the pixel positions. */
    fun writeToYuv420(
        nv21: ByteArray,
        width: Int,
        height: Int,
        y: ByteBuffer,
        yRowStride: Int,
        yPixelStride: Int,
        u: ByteBuffer,
        uRowStride: Int,
        uPixelStride: Int,
        v: ByteBuffer,
        vRowStride: Int,
        vPixelStride: Int,
    ) {
        require(nv21.size >= size(width, height))
        var i = 0
        for (row in 0 until height) {
            val base = row * yRowStride
            for (col in 0 until width) y.put(base + col * yPixelStride, nv21[i++])
        }
        for (row in 0 until height / 2) {
            for (col in 0 until width / 2) {
                v.put(row * vRowStride + col * vPixelStride, nv21[i++])
                u.put(row * uRowStride + col * uPixelStride, nv21[i++])
            }
        }
    }

    /** Converts ARGB pixels to NV21 with BT.601 limited range; chroma comes from each 2x2 block's top-left pixel. */
    fun fromArgb(pixels: IntArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(size(width, height))
        require(pixels.size >= width * height)
        var chroma = width * height
        for (row in 0 until height) {
            for (col in 0 until width) {
                val p = pixels[row * width + col]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                out[row * width + col] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                if (row % 2 == 0 && col % 2 == 0) {
                    out[chroma++] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
                    out[chroma++] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                }
            }
        }
        return out
    }
}
