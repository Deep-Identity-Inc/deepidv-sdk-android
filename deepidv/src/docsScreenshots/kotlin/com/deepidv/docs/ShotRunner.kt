package com.deepidv.docs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Rule

/**
 * One screenshot: the file it is written to (without `.png`), whether the
 * screen is dark (for the device's bars and bezel), how long the screen's
 * entrance animations are given to settle, and the screen.
 */
internal class Shot(
    val name: String,
    val darkScreen: Boolean,
    val settleMillis: Long = SETTLE_MILLIS,
    val content: @Composable () -> Unit,
)

/** Long enough for every entrance animation and spring the screens play. */
internal const val SETTLE_MILLIS = 2_500L

/**
 * Renders shots on one device, one after the other in a single activity, each
 * in a fresh composition. The frame clock is driven by hand, so a screen is
 * captured at a known moment of its animations rather than whenever the test
 * happens to look.
 */
abstract class ShotRunner internal constructor(private val spec: DeviceSpec) {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val outDir: File = File(
        System.getProperty("deepidv.docs.out") ?: error("deepidv.docs.out is not set: run tools/render-doc-screenshots.sh"),
    ).also { it.mkdirs() }

    internal fun render(shots: List<Shot>) {
        var current by mutableStateOf<Shot?>(null)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            current?.let { shot ->
                key(shot.name) {
                    Device(spec, shot.darkScreen) { shot.content() }
                }
            }
        }
        for (shot in shots) {
            rule.runOnUiThread {
                current = shot
                Snapshot.sendApplyNotifications()
            }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(shot.settleMillis)
            rule.waitForIdle()
            rule.onNodeWithTag(DEVICE_TAG).captureRoboImage(File(outDir, "${shot.name}.png"))
        }
    }
}
