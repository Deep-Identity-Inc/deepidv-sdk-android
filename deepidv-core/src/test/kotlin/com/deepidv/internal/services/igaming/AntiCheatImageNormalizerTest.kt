package com.deepidv.internal.services.igaming

import com.deepidv.DeepIDVException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A codec that answers from a script: [longest] is the decoded longest side
 * (`null` means "not an image"), and each rung encodes to `dim * 10` bytes unless
 * [failAt] names it. Every requested rung is recorded.
 */
internal class FakeAntiCheatImageCodec(
    private val longest: Int?,
    private val failAt: Set<Int> = emptySet(),
    private val onLongestSide: () -> Unit = {},
) : AntiCheatImageCodec {
    val rungs = mutableListOf<Int>()
    var longestSideCalls = 0

    override fun longestSide(bytes: ByteArray): Int? {
        longestSideCalls++
        onLongestSide()
        return longest
    }

    override fun encodeThumbnail(bytes: ByteArray, maxDimension: Int, quality: Int): ByteArray? {
        rungs += maxDimension
        return if (maxDimension in failAt) null else ByteArray(maxDimension * 10)
    }
}

private fun base64Size(count: Int): Int = (count + 2) / 3 * 4

class AntiCheatImageNormalizerTest {

    // iOS: passesSmallDataThroughByteIdentical
    @Test
    fun `small data passes through byte-identical`() {
        val original = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)
        val codec = FakeAntiCheatImageCodec(longest = 800)

        val result = AntiCheatImageNormalizer.normalize(original, maxBase64Bytes = 1_000, codec = codec)

        assertSame(original, result)
        assertEquals(0, codec.longestSideCalls)
        assertTrue(codec.rungs.isEmpty())
    }

    // iOS: downscalesOversizedImageUnderTheCap
    @Test
    fun `an oversized image is downscaled under the cap`() {
        val codec = FakeAntiCheatImageCodec(longest = 800)
        val cap = base64Size(400 * 10)

        val result = AntiCheatImageNormalizer.normalize(ByteArray(100_000), cap, codec)

        assertEquals(4000, result.size)
        assertEquals(listOf(800, 400), codec.rungs)
    }

    // iOS: oversizedNonImageDataThrowsValidation
    @Test
    fun `oversized data that is not an image fails validation`() {
        val codec = FakeAntiCheatImageCodec(longest = null)

        val error = assertFailsWith<DeepIDVException> {
            AntiCheatImageNormalizer.normalize(ByteArray(100_000), maxBase64Bytes = 1_000, codec = codec)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertTrue(error.message.contains("could not be decoded"), error.message)
    }

    // iOS: impossibleCapThrowsValidation
    @Test
    fun `a cap no rung can meet fails validation`() {
        val codec = FakeAntiCheatImageCodec(longest = 800)

        val error = assertFailsWith<DeepIDVException> {
            AntiCheatImageNormalizer.normalize(ByteArray(100_000), maxBase64Bytes = 32, codec = codec)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(listOf(800, 400, 200, 100), codec.rungs)
    }

    @Test
    fun `the ladder starts at the ceiling for a large image`() {
        val codec = FakeAntiCheatImageCodec(longest = 5000)

        val result = AntiCheatImageNormalizer.normalize(
            ByteArray(100_000),
            maxBase64Bytes = base64Size(2048 * 10),
            codec = codec,
        )

        assertEquals(listOf(AntiCheatImageNormalizer.FIRST_RUNG_CEILING), codec.rungs)
        assertEquals(2048 * 10, result.size)
    }

    @Test
    fun `a rung that fails to encode is skipped`() {
        // 800 would have fit the cap, but it fails to encode, so 400 is used.
        val codec = FakeAntiCheatImageCodec(longest = 800, failAt = setOf(800))

        val result = AntiCheatImageNormalizer.normalize(
            ByteArray(100_000),
            maxBase64Bytes = base64Size(800 * 10),
            codec = codec,
        )

        assertEquals(listOf(800, 400), codec.rungs)
        assertEquals(4000, result.size)
    }
}
