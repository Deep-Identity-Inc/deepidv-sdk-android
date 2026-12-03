package com.deepidv.ui.capture.image

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Nv21Test {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `a padded yuv frame packs into nv21`() {
        val y = ByteBuffer.wrap(bytes(1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0))
        val u = ByteBuffer.wrap(bytes(10, 0, 11, 0))
        val v = ByteBuffer.wrap(bytes(20, 0, 21, 0))

        val out = Nv21.fromYuv420(4, 2, y, 6, 1, u, 4, 2, v, 4, 2)

        assertContentEquals(bytes(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), out)
    }

    @Test
    fun `nv21 unpacks into strided planes`() {
        val nv21 = bytes(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11)
        val yArr = ByteArray(12)
        val uArr = ByteArray(4)
        val vArr = ByteArray(4)

        Nv21.writeToYuv420(
            nv21, 4, 2,
            ByteBuffer.wrap(yArr), 6, 1,
            ByteBuffer.wrap(uArr), 4, 2,
            ByteBuffer.wrap(vArr), 4, 2,
        )

        assertContentEquals(bytes(1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0), yArr)
        assertEquals(10, uArr[0].toInt())
        assertEquals(11, uArr[2].toInt())
        assertEquals(20, vArr[0].toInt())
        assertEquals(21, vArr[2].toInt())
    }

    @Test
    fun `argb converts with bt601 limited range`() {
        fun convert(argb: Int): Triple<Int, Int, Int> {
            val out = Nv21.fromArgb(IntArray(4) { argb }, 2, 2)
            return Triple(out[0].toInt() and 0xFF, out[4].toInt() and 0xFF, out[5].toInt() and 0xFF)
        }

        // Triple is (Y, V, U) read from the NV21 layout: V first, then U.
        assertEquals(Triple(235, 128, 128), convert(0xFFFFFFFF.toInt()))
        assertEquals(16, convert(0xFF000000.toInt()).first)
        assertEquals(Triple(82, 240, 90), convert(0xFFFF0000.toInt()))
    }

    @Test
    fun `odd sizes are refused`() {
        assertFailsWith<IllegalArgumentException> { Nv21.size(3, 2) }
        assertEquals(12, Nv21.size(4, 2))
    }
}
