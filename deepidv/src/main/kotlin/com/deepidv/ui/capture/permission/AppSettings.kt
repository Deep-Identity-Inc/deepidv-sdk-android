package com.deepidv.ui.capture.permission

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Opens this app's entry in the system settings.
 *
 * The only way back from a permanently refused permission: Android will not
 * prompt again, so the capture screens offer this instead of a button that would
 * quietly do nothing. The new-task flag is there because the SDK is handed a
 * `Context` and cannot assume it is an Activity.
 *
 * Some devices (kiosk builds, work profiles, stripped ROMs) have no activity for
 * the app-details screen; the general settings screen is tried instead, and if
 * that is missing too the tap does nothing rather than crashing the host.
 */
internal fun openAppSettings(context: Context) {
    val appDetails = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (startIfPresent(context, appDetails)) return
    startIfPresent(context, Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun startIfPresent(context: Context, intent: Intent): Boolean =
    try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
