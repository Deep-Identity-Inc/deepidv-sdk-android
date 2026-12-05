package com.deepidv.internal.services.igaming

import com.deepidv.DeepIDVException

/**
 * The image operations the normalizer needs, kept behind a seam so the ladder
 * runs under plain JVM tests. Production uses [BitmapAntiCheatImageCodec].
 */
internal interface AntiCheatImageCodec {
    /** The image's longest pixel side, read without decoding it, or `null` when it is not a decodable image. */
    fun longestSide(bytes: ByteArray): Int?

    /**
     * Decodes the image, applies its EXIF orientation, scales its longest side
     * down to [maxDimension] and re-encodes it as JPEG at [quality] (0–100).
     * Returns `null` when any of that fails.
     */
    fun encodeThumbnail(bytes: ByteArray, maxDimension: Int, quality: Int): ByteArray?
}

/**
 * Fits an anti-cheat image under the endpoint's JSON body cap.
 *
 * The endpoint takes the image as inline base64 under a 5 MB body limit, and
 * face dedup does not need a 12 MP frame. An image whose base64 form already
 * fits passes through **byte-identical**, never silently re-encoded. An
 * oversized one is downscaled through a halving ladder and re-encoded as JPEG
 * until it fits. Only data that is oversized *and* not a decodable image, or
 * that no rung can shrink enough, fails, as [DeepIDVException.Kind.VALIDATION]
 * before any network I/O.
 */
internal object AntiCheatImageNormalizer {
    /** The first rung's ceiling; face matching is comfortable well below it. */
    const val FIRST_RUNG_CEILING = 2048

    /** Below this an image is useless for face matching, so the ladder gives up. */
    const val SMALLEST_RUNG = 64

    const val JPEG_QUALITY = 80

    /**
     * Returns [bytes] unchanged when their base64 form fits [maxBase64Bytes],
     * otherwise a downscaled JPEG that fits.
     */
    fun normalize(bytes: ByteArray, maxBase64Bytes: Int, codec: AntiCheatImageCodec): ByteArray {
        if (base64Size(bytes.size) <= maxBase64Bytes) return bytes

        val longest = codec.longestSide(bytes)
            ?: throw DeepIDVException.validation(
                "Image is too large for the anti-cheat check and could not be decoded for " +
                    "downscaling — the base64 payload must stay under the API's 5 MB body limit.",
            )

        // Halve from the image's own longest side (capped at the ceiling), so even
        // an already-small image keeps shrinking until it fits or hits the floor.
        var dim = minOf(FIRST_RUNG_CEILING, longest)
        while (dim >= SMALLEST_RUNG) {
            codec.encodeThumbnail(bytes, dim, JPEG_QUALITY)?.let {
                if (base64Size(it.size) <= maxBase64Bytes) return it
            }
            dim /= 2
        }

        throw DeepIDVException.validation(
            "Image is too large for the anti-cheat check — downscaling could not bring the " +
                "base64 payload under the API's 5 MB body limit.",
        )
    }

    /**
     * The exact base64 length of [count] raw bytes, without encoding them. In
     * `Long` so an array near `Int.MAX_VALUE` cannot overflow into a pass-through.
     */
    private fun base64Size(count: Int): Long = (count + 2L) / 3 * 4
}
