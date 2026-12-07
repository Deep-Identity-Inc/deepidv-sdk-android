package com.deepidv.docs

import android.content.Context
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * The Android device drawn around each rendered screen: a phone (or a
 * landscape tablet) with a thin bezel, a centred punch-hole camera, a status
 * bar ("9:41", wifi, signal, battery) and the gesture-navigation handle.
 *
 * The SDK draws edge to edge and pads itself with WindowInsets.safeDrawing, so
 * the screen is hosted in its own ComposeView that is handed status-bar and
 * navigation-bar insets matching the drawn bars ([InsetsHost]).
 */

/** The node every shot captures. */
internal const val DEVICE_TAG = "docs-device"

/** A device's geometry, in dp. */
internal data class DeviceSpec(
    val width: Dp,
    val height: Dp,
    val bezel: Dp,
    val cornerRadius: Dp,
    val statusBar: Dp,
    val navBar: Dp,
    val punchHole: Dp,
    val handleWidth: Dp,
    val tablet: Boolean,
) {
    companion object {
        /**
         * A 19.5:9-class phone with a 392 dp wide screen, close to the iOS
         * shots' 393 pt, so text wraps as it would on a common Android phone.
         * At the render density (4x) it is 1600 x 3470 px, which scales to the
         * iOS single-screen size, 640 x 1388, exactly.
         */
        val Phone = DeviceSpec(
            width = 400.dp,
            height = 867.5.dp,
            bezel = 4.dp,
            cornerRadius = 46.dp,
            statusBar = 40.dp,
            navBar = 24.dp,
            punchHole = 12.dp,
            handleWidth = 108.dp,
            tablet = false,
        )

        /**
         * A 4:3 landscape tablet, the size of the iOS iPad shots' 1400 x 1050 at
         * the render density (2x: 2688 x 2016 px).
         */
        val Tablet = DeviceSpec(
            width = 1344.dp,
            height = 1008.dp,
            bezel = 6.dp,
            cornerRadius = 26.dp,
            statusBar = 32.dp,
            navBar = 24.dp,
            punchHole = 10.dp,
            handleWidth = 160.dp,
            tablet = true,
        )
    }
}

/**
 * [content] on a device. [darkScreen] picks the status-bar and handle colours
 * (light on a dark screen) and the bezel: a near-black bezel round a dark
 * screen, a light edge round a light one, as the iOS frames do.
 */
@Composable
internal fun Device(spec: DeviceSpec, darkScreen: Boolean, content: @Composable () -> Unit) {
    val outer = RoundedCornerShape(spec.cornerRadius)
    val inner = RoundedCornerShape(spec.cornerRadius - spec.bezel)
    val bezel = if (darkScreen) Color(0xFF0D0E10) else Color(0xFFE1E2E6)
    val edge = if (darkScreen) Color(0xFF34363B) else Color(0xFFC6C8CD)
    val ink = if (darkScreen) Color.White else Color(0xFF1B1C1F)
    Box(
        Modifier
            .testTag(DEVICE_TAG)
            .size(spec.width, spec.height)
            .background(bezel, outer)
            .border(1.dp, edge, outer)
            .padding(spec.bezel),
    ) {
        Box(Modifier.fillMaxSize().clip(inner).background(Color.Black)) {
            InsetsHost(top = spec.statusBar, bottom = spec.navBar, content = content)
            StatusBar(spec, ink)
            PunchHole(spec)
            GestureHandle(spec, ink, darkScreen)
        }
    }
}

/** Hosts [content] in a ComposeView that sees [top] and [bottom] as the system bars' insets. */
@Composable
private fun InsetsHost(top: Dp, bottom: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val topPx = with(density) { top.roundToPx() }
    val bottomPx = with(density) { bottom.roundToPx() }
    val latest by rememberUpdatedState(content)
    AndroidView(
        factory = { context ->
            FixedInsetsLayout(context, topPx, bottomPx).apply {
                addView(ComposeView(context).apply { setContent { latest() } })
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Hands its children fixed status- and navigation-bar insets, whatever the window says. */
private class FixedInsetsLayout(context: Context, private val top: Int, private val bottom: Int) :
    FrameLayout(context) {
    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val status = WindowInsetsCompat.Type.statusBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        val gestures = WindowInsetsCompat.Type.systemGestures()
        val fixed = WindowInsetsCompat.Builder()
            .setInsets(status, Insets.of(0, top, 0, 0))
            .setInsetsIgnoringVisibility(status, Insets.of(0, top, 0, 0))
            .setVisible(status, true)
            .setInsets(nav, Insets.of(0, 0, 0, bottom))
            .setInsetsIgnoringVisibility(nav, Insets.of(0, 0, 0, bottom))
            .setVisible(nav, true)
            .setInsets(gestures, Insets.of(0, top, 0, bottom))
            .build()
            .toWindowInsets()!!
        super.dispatchApplyWindowInsets(fixed)
        return insets
    }
}

/** "9:41" on the left (with the date on a tablet); wifi, signal and battery on the right. */
@Composable
private fun StatusBar(spec: DeviceSpec, ink: Color) {
    val side = if (spec.tablet) 22.dp else 26.dp
    Row(
        Modifier.fillMaxWidth().height(spec.statusBar).padding(start = side, end = side),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            if (spec.tablet) "9:41  Tue, Nov 10" else "9:41",
            style = TextStyle(
                color = ink,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.SansSerif,
                letterSpacing = 0.1.sp,
            ),
        )
        Spacer(Modifier.weight(1f))
        WifiIcon(ink, Modifier.size(17.dp))
        Spacer(Modifier.width(5.dp))
        if (!spec.tablet) {
            SignalIcon(ink, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        BatteryIcon(ink, Modifier.size(width = 24.dp, height = 12.dp))
    }
}

/** Material's wifi glyph: a full fan. */
@Composable
private fun WifiIcon(ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // A 90-degree wedge from the bottom point, its top edge an arc.
        val apex = Offset(w / 2, h * 0.86f)
        val radius = h * 0.80f
        val path = Path().apply {
            moveTo(apex.x, apex.y)
            val start = -135.0
            for (i in 0..36) {
                val a = (start + 90.0 * i / 36) * PI / 180
                lineTo(apex.x + radius * cos(a).toFloat(), apex.y + radius * sin(a).toFloat())
            }
            close()
        }
        drawPath(path, ink)
    }
}

/** Material's cellular glyph: a right triangle, full. */
@Composable
private fun SignalIcon(ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val r = w * 0.08f
        val path = Path().apply {
            moveTo(w * 0.92f, h * 0.08f)
            lineTo(w * 0.92f, h * 0.92f - r)
            quadraticTo(w * 0.92f, h * 0.92f, w * 0.92f - r, h * 0.92f)
            lineTo(w * 0.10f, h * 0.92f)
            close()
        }
        drawPath(path, ink)
    }
}

/** A horizontal battery, almost full, with its cap: the Android 16 status-bar battery. */
@Composable
private fun BatteryIcon(ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val capWidth = size.width * 0.07f
        val body = Size(size.width - capWidth - 1.dp.toPx(), size.height)
        val radius = CornerRadius(size.height * 0.32f)
        drawRoundRect(ink.copy(alpha = 0.4f), size = body, cornerRadius = radius)
        // Level: 90 %.
        drawRoundRect(ink, size = Size(body.width * 0.9f, body.height), cornerRadius = radius)
        drawRoundRect(
            ink.copy(alpha = 0.4f),
            topLeft = Offset(body.width + 1.dp.toPx(), size.height * 0.3f),
            size = Size(capWidth, size.height * 0.4f),
            cornerRadius = CornerRadius(capWidth / 2),
        )
    }
}

/** The front camera: a small black circle with a faint lens ring, centred in the status bar. */
@Composable
private fun PunchHole(spec: DeviceSpec) {
    Box(Modifier.fillMaxWidth().height(spec.statusBar), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(spec.punchHole)) {
            val r = size.minDimension / 2
            drawCircle(Color(0xFF050505), r)
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0xFF2A2F3A), Color(0xFF0B0C10)),
                    center = center,
                    radius = r * 0.55f,
                ),
                r * 0.55f,
            )
            drawCircle(Color(0xFF3C4250).copy(alpha = 0.7f), r * 0.55f, style = Stroke(0.6.dp.toPx()))
            drawCircle(Color.White.copy(alpha = 0.35f), r * 0.12f, center = Offset(center.x - r * 0.2f, center.y - r * 0.2f))
        }
    }
}

/** The gesture-navigation handle, centred in the navigation bar. */
@Composable
private fun GestureHandle(spec: DeviceSpec, ink: Color, darkScreen: Boolean) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier
                .offset(y = -(spec.navBar - 4.dp) / 2)
                .size(spec.handleWidth, 4.dp)
                .background(ink.copy(alpha = if (darkScreen) 0.9f else 0.8f), CircleShape),
        )
    }
}
