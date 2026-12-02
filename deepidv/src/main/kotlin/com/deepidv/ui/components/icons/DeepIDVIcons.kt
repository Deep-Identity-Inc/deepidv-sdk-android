// Path data below is from Material Icons (filled), Copyright Google LLC,
// licensed under the Apache License 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
// Source: androidx.compose.material:material-icons-core / -extended 1.7.8 (Icons.Filled.*), same licence.
package com.deepidv.ui.components.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * One icon per SF Symbol the iOS SDK uses. Filled black; callers tint them.
 * The SDK has no Material or material-icons dependency, so they live here.
 */
internal object DeepIDVIcons {
    /** iOS `lock.fill`. */
    val Lock: ImageVector = icon(
        "Lock",
        "M18 8 h-1 L17 6 c0 -2.76 -2.24 -5 -5 -5 S7 3.24 7 6 v2 L6 8 c-1.1 0 -2 0.9 -2 2 v10 " +
            "c0 1.1 0.9 2 2 2 h12 c1.1 0 2 -0.9 2 -2 L20 10 c0 -1.1 -0.9 -2 -2 -2 Z M12 17 " +
            "c-1.1 0 -2 -0.9 -2 -2 s0.9 -2 2 -2 s2 0.9 2 2 s-0.9 2 -2 2 Z M15.1 8 L8.9 8 L8.9 6 " +
            "c0 -1.71 1.39 -3.1 3.1 -3.1 c1.71 0 3.1 1.39 3.1 3.1 v2 Z",
    )

    /** iOS `lock.shield.fill`. */
    val Security: ImageVector = icon(
        "Security",
        "M12 1 L3 5 v6 c0 5.55 3.84 10.74 9 12 c5.16 -1.26 9 -6.45 9 -12 L21 5 l-9 -4 Z " +
            "M12 11.99 h7 c-0.53 4.12 -3.28 7.79 -7 8.94 L12 12 L5 12 L5 6.3 l7 -3.11 v8.8 Z",
    )

    /** iOS `arrow.triangle.2.circlepath`. */
    val Sync: ImageVector = icon(
        "Sync",
        "M12 4 L12 1 L8 5 l4 4 L12 6 c3.31 0 6 2.69 6 6 c0 1.01 -0.25 1.97 -0.7 2.8 " +
            "l1.46 1.46 C19.54 15.03 20 13.57 20 12 c0 -4.42 -3.58 -8 -8 -8 Z M12 18 " +
            "c-3.31 0 -6 -2.69 -6 -6 c0 -1.01 0.25 -1.97 0.7 -2.8 L5.24 7.74 " +
            "C4.46 8.97 4 10.43 4 12 c0 4.42 3.58 8 8 8 v3 l4 -4 l-4 -4 v3 Z",
    )

    /** iOS `checkmark.shield.fill`. */
    val VerifiedUser: ImageVector = icon(
        "VerifiedUser",
        "M12 1 L3 5 v6 c0 5.55 3.84 10.74 9 12 c5.16 -1.26 9 -6.45 9 -12 L21 5 l-9 -4 Z " +
            "M10 17 l-4 -4 l1.41 -1.41 L10 14.17 l6.59 -6.59 L18 9 l-8 8 Z",
    )

    /** iOS `faceid`. */
    val Face: ImageVector = icon(
        "Face",
        "M9 11.75 c-0.69 0 -1.25 0.56 -1.25 1.25 s0.56 1.25 1.25 1.25 s1.25 -0.56 1.25 -1.25 " +
            "s-0.56 -1.25 -1.25 -1.25 Z M15 11.75 c-0.69 0 -1.25 0.56 -1.25 1.25 " +
            "s0.56 1.25 1.25 1.25 s1.25 -0.56 1.25 -1.25 s-0.56 -1.25 -1.25 -1.25 Z M12 2 " +
            "C6.48 2 2 6.48 2 12 s4.48 10 10 10 s10 -4.48 10 -10 S17.52 2 12 2 Z M12 20 " +
            "c-4.41 0 -8 -3.59 -8 -8 c0 -0.29 0.02 -0.58 0.05 -0.86 " +
            "c2.36 -1.05 4.23 -2.98 5.21 -5.37 C11.07 8.33 14.05 10 17.42 10 " +
            "c0.78 0 1.53 -0.09 2.25 -0.26 c0.21 0.71 0.33 1.47 0.33 2.26 c0 4.41 -3.59 8 -8 8 Z",
    )

    /** iOS `person.text.rectangle`. */
    val Badge: ImageVector = icon(
        "Badge",
        "M20 7 h-5 V4 c0 -1.1 -0.9 -2 -2 -2 h-2 C9.9 2 9 2.9 9 4 v3 H4 C2.9 7 2 7.9 2 9 v11 " +
            "c0 1.1 0.9 2 2 2 h16 c1.1 0 2 -0.9 2 -2 V9 C22 7.9 21.1 7 20 7 Z M9 12 " +
            "c0.83 0 1.5 0.67 1.5 1.5 S9.83 15 9 15 s-1.5 -0.67 -1.5 -1.5 S8.17 12 9 12 Z M12 18 " +
            "H6 v-0.75 c0 -1 2 -1.5 3 -1.5 s3 0.5 3 1.5 V18 Z M13 9 h-2 V4 h2 V9 Z M18 16.5 h-4 " +
            "V15 h4 V16.5 Z M18 13.5 h-4 V12 h4 V13.5 Z",
    )

    /** iOS `paperplane.fill`. */
    val Send: ImageVector = icon("Send", "M2.01 21 L23 12 L2.01 3 L2 10 l15 2 l-15 2 Z")

    /** iOS `exclamationmark`. */
    val PriorityHigh: ImageVector = icon(
        "PriorityHigh",
        "M12 19 m-2 0 a2 2 0 1 1 4 0 a2 2 0 1 1 -4 0 M10 3 h4 v12 h-4 Z",
    )

    /** iOS `arrow.clockwise`. */
    val Refresh: ImageVector = icon(
        "Refresh",
        "M17.65 6.35 C16.2 4.9 14.21 4 12 4 c-4.42 0 -7.99 3.58 -7.99 8 s3.57 8 7.99 8 " +
            "c3.73 0 6.84 -2.55 7.73 -6 h-2.08 c-0.82 2.33 -3.04 4 -5.65 4 " +
            "c-3.31 0 -6 -2.69 -6 -6 s2.69 -6 6 -6 c1.66 0 3.14 0.69 4.22 1.78 L13 11 h7 V4 " +
            "l-2.35 2.35 Z",
    )

    /** iOS `camera.fill`. */
    val PhotoCamera: ImageVector = icon(
        "PhotoCamera",
        "M12 12 m-3.2 0 a3.2 3.2 0 1 1 6.4 0 a3.2 3.2 0 1 1 -6.4 0 M9 2 L7.17 4 L4 4 " +
            "c-1.1 0 -2 0.9 -2 2 v12 c0 1.1 0.9 2 2 2 h16 c1.1 0 2 -0.9 2 -2 L22 6 " +
            "c0 -1.1 -0.9 -2 -2 -2 h-3.17 L15 2 L9 2 Z M12 17 c-2.76 0 -5 -2.24 -5 -5 " +
            "s2.24 -5 5 -5 s5 2.24 5 5 s-2.24 5 -5 5 Z",
    )

    /** iOS `xmark`. */
    val Close: ImageVector = icon(
        "Close",
        "M19 6.41 L17.59 5 L12 10.59 L6.41 5 L5 6.41 L10.59 12 L5 17.59 L6.41 19 L12 13.41 " +
            "L17.59 19 L19 17.59 L13.41 12 Z",
    )

    /** iOS `person.crop.square`. */
    val AccountBox: ImageVector = icon(
        "AccountBox",
        "M19 3 H5 C3.9 3 3 3.9 3 5 v14 c0 1.1 0.9 2 2 2 h14 c1.1 0 2 -0.9 2 -2 V5 " +
            "C21 3.9 20.1 3 19 3 Z M12 6 c1.93 0 3.5 1.57 3.5 3.5 c0 1.93 -1.57 3.5 -3.5 3.5 " +
            "s-3.5 -1.57 -3.5 -3.5 C8.5 7.57 10.07 6 12 6 Z M19 19 H5 v-0.23 " +
            "c0 -0.62 0.28 -1.2 0.76 -1.58 C7.47 15.82 9.64 15 12 15 s4.53 0.82 6.24 2.19 " +
            "c0.48 0.38 0.76 0.97 0.76 1.58 V19 Z",
    )

    val all: List<ImageVector> = listOf(
        Lock, Security, Sync, VerifiedUser, Face, Badge,
        Send, PriorityHigh, Refresh, PhotoCamera, Close, AccountBox,
    )

    private fun icon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
}
