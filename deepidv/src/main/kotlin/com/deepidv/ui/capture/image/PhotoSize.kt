package com.deepidv.ui.capture.image

/** Which of the photo sizes a camera offers document capture takes. */
internal object PhotoSize {

    /**
     * The most pixels taken: 12 MP, a 4032 x 3024 photo. Larger sizes (the
     * 48 MP of recent phones) are slower to take and too heavy to upload.
     */
    const val MAX_PIXELS: Int = 4032 * 3024

    /** The (width, height) with the most pixels, up to [MAX_PIXELS]; null when none fits. */
    fun largest(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? = largestFirst(sizes).firstOrNull()

    /**
     * The sizes of at most [maxPixels], most pixels first (ties keep their
     * order). The document camera's still filter, so the camera and [largest]
     * pick the same photo.
     */
    fun largestFirst(sizes: List<Pair<Int, Int>>, maxPixels: Int = MAX_PIXELS): List<Pair<Int, Int>> = sizes
        .filter { (width, height) -> pixels(width, height) in 1..maxPixels.toLong() }
        .sortedByDescending { (width, height) -> pixels(width, height) }

    private fun pixels(width: Int, height: Int): Long =
        if (width <= 0 || height <= 0) 0L else width.toLong() * height
}
