package com.deepidv.ui.capture.permission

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
 */
internal fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
