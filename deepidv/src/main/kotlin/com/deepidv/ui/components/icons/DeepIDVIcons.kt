// Path data below is from Material Icons (filled), Copyright Google LLC,
// licensed under the Apache License 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
// Source: google/material-design-icons, src/<category>/<name>/materialicons/24px.svg.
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
        "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12" +
            "c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z" +
            "m3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z",
    )

    /** iOS `lock.shield.fill`. */
    val Security: ImageVector = icon(
        "Security",
        "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4zm0 10.99h7" +
            "c-.53 4.12-3.28 7.79-7 8.94V12H5V6.3l7-3.11v8.8z",
    )

    /** iOS `arrow.triangle.2.circlepath`. */
    val Sync: ImageVector = icon(
        "Sync",
        "M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46" +
            "C19.54 15.03 20 13.57 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8" +
            "L5.24 7.74C4.46 8.97 4 10.43 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z",
    )

    /** iOS `checkmark.shield.fill`. */
    val VerifiedUser: ImageVector = icon(
        "VerifiedUser",
        "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4zm-2 16l-4-4" +
            "1.41-1.41L10 14.17l6.59-6.59L18 9l-8 8z",
    )

    /** iOS `faceid`. */
    val Face: ImageVector = icon(
        "Face",
        "M9 11.75c-.69 0-1.25.56-1.25 1.25s.56 1.25 1.25 1.25 1.25-.56 1.25-1.25-.56-1.25-1.25-1.25z" +
            "m6 0c-.69 0-1.25.56-1.25 1.25s.56 1.25 1.25 1.25 1.25-.56 1.25-1.25-.56-1.25-1.25-1.25z" +
            "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18" +
            "c-4.41 0-8-3.59-8-8 0-.29.02-.58.05-.86 2.36-1.05 4.23-2.98 5.21-5.37" +
            "C11.07 8.33 14.05 10 17.42 10c.78 0 1.53-.09 2.25-.26.21.71.33 1.47.33 2.26 0 4.41-3.59 8-8 8z",
    )

    /** iOS `person.text.rectangle`. */
    val Badge: ImageVector = icon(
        "Badge",
        "M20 7h-5V4c0-1.1-.9-2-2-2h-2c-1.1 0-2 .9-2 2v3H4c-1.1 0-2 .9-2 2v11c0 1.1.9 2 2 2h16" +
            "c1.1 0 2-.9 2-2V9c0-1.1-.9-2-2-2zM9 12c.83 0 1.5.67 1.5 1.5S9.83 15 9 15s-1.5-.67-1.5-1.5" +
            "S8.17 12 9 12zm3 6H6v-.75c0-1 2-1.5 3-1.5s3 .5 3 1.5V18zm1-9h-2V4h2v5z" +
            "m5 7.5h-4V15h4v1.5zm0-3h-4V12h4v1.5z",
    )

    /** iOS `paperplane.fill`. */
    val Send: ImageVector = icon("Send", "M2.01 21L23 12 2.01 3 2 10l15 2-15 2z")

    /** iOS `exclamationmark`. */
    val PriorityHigh: ImageVector = icon(
        "PriorityHigh",
        "M10 3h4v12h-4z" +
            "M12 17c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
    )

    /** iOS `arrow.clockwise`. */
    val Refresh: ImageVector = icon(
        "Refresh",
        "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8" +
            "c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6" +
            "c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z",
    )

    /** iOS `camera.fill`. */
    val PhotoCamera: ImageVector = icon(
        "PhotoCamera",
        "M12 8.8a3.2 3.2 0 1 0 0 6.4 3.2 3.2 0 0 0 0-6.4z" +
            "M9 2L7.17 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2h-3.17L15 2H9z" +
            "m3 15c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z",
    )

    /** iOS `xmark`. */
    val Close: ImageVector = icon(
        "Close",
        "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19" +
            " 19 17.59 13.41 12z",
    )

    /** iOS `person.crop.square`. */
    val AccountBox: ImageVector = icon(
        "AccountBox",
        "M3 5v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2H5c-1.11 0-2 .9-2 2z" +
            "m12 4c0 1.66-1.34 3-3 3s-3-1.34-3-3 1.34-3 3-3 3 1.34 3 3z" +
            "m-9 8c0-2 4-3.1 6-3.1s6 1.1 6 3.1v1H6v-1z",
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
