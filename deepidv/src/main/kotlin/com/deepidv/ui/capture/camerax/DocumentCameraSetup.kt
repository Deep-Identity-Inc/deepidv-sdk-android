package com.deepidv.ui.capture.camerax

import android.util.Size
import com.deepidv.DocumentCamera
import com.deepidv.ui.capture.image.PhotoSize
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * How [CameraXController] sets the camera up for document capture. Passing one
 * opts in; without it the controller keeps its original setup, so no other
 * screen's camera changes.
 *
 * Preview, analysis and still are all 4:3, so the still shows what the preview
 * showed and the drawn frame can be cut out of it. Analysis aims at
 * [analysisSize]; the still is the largest size of at most [maxStillPixels];
 * at most one analysis frame per [colourEvery] also carries a colour copy.
 */
internal data class DocumentCameraSetup(
    val camera: DocumentCamera,
    val analysisSize: Size = Size(1280, 960),
    val maxStillPixels: Int = PhotoSize.MAX_PIXELS,
    val colourEvery: Duration = 200.milliseconds,
)

/** A side of the device a camera faces. */
internal enum class Lens { FRONT, BACK }

/**
 * The lens to open for [camera]: the requested one when the device has it,
 * otherwise the other one (a kiosk tablet without a back camera still
 * captures), or null when the device has neither.
 */
internal fun lensFor(camera: DocumentCamera, hasFront: Boolean, hasBack: Boolean): Lens? {
    val requested = if (camera == DocumentCamera.FRONT) Lens.FRONT else Lens.BACK
    val other = if (requested == Lens.FRONT) Lens.BACK else Lens.FRONT
    fun present(lens: Lens) = if (lens == Lens.FRONT) hasFront else hasBack
    return when {
        present(requested) -> requested
        present(other) -> other
        else -> null
    }
}

/**
 * Whether the preview must be flipped by hand to show the scene unmirrored:
 * the front camera's preview is mirrored, and `MirrorMode.MIRROR_MODE_OFF`
 * only reaches the preview from API 33.
 */
internal fun previewNeedsManualUnmirror(lens: Lens, sdkInt: Int): Boolean =
    lens == Lens.FRONT && sdkInt < 33

/** Whether a colour copy is due at [nowNanos], the last one having been taken at [lastNanos] (null: none yet). */
internal fun colourDue(lastNanos: Long?, nowNanos: Long, every: Duration): Boolean =
    lastNanos == null || nowNanos - lastNanos >= every.inWholeNanoseconds
