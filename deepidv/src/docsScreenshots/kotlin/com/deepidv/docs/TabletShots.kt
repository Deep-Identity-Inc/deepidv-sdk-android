package com.deepidv.docs

import com.deepidv.ChallengeType
import com.deepidv.ui.capture.document.CaptureStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The landscape tablet screenshots, the Android counterparts of the iOS iPad
 * shots: 2688 x 2016 px devices, scaled to 1400 x 1050 by the script.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1400dp-h1060dp-land-xhdpi")
class TabletShots : ShotRunner(DeviceSpec.Tablet) {

    @Test
    fun tablet() = render(
        listOf(
            Shot("document-capture-ipad", darkScreen = true) {
                DocumentCameraShot(CaptureStage.HoldStill, shown = ontario, holdProgress = 0.55f)
            },
            Shot("liveness-ipad", darkScreen = true) {
                LivenessShot(ChallengeType.FACE_MOVEMENT, centered = true, progress = 0.66f)
            },
        ),
    )
}
