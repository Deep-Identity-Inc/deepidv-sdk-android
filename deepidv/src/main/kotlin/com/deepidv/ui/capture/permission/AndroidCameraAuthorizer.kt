package com.deepidv.ui.capture.permission

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.Channel

/**
 * The real permission check, backed by the platform.
 *
 * Android reports only two things directly: granted, or not granted. It offers
 * no way to tell "has not been asked" from "was refused for good" without an
 * Activity in hand, so this remembers the answer to its own prompt: before one
 * has been declined the state reads as undecided, and afterwards as denied. That
 * is the distinction a capture screen actually acts on — whether prompting again
 * is worth doing, or whether it should send the person to Settings.
 *
 * [prompt] is supplied by the composable that owns the launcher, because
 * requesting a permission is something only a composition can start.
 */
internal class AndroidCameraAuthorizer(
    private val context: Context,
    private val prompt: suspend () -> Boolean,
) : CameraAuthorizer {

    private var declined = false

    override fun status(): CameraAuthorizationStatus = when {
        context.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED -> CameraAuthorizationStatus.AUTHORIZED
        declined -> CameraAuthorizationStatus.DENIED
        else -> CameraAuthorizationStatus.NOT_DETERMINED
    }

    override suspend fun request(): Boolean {
        val granted = prompt()
        if (!granted) declined = true
        return granted
    }
}

/**
 * Builds an authorizer wired to a permission launcher for the current screen.
 *
 * The launcher hands its answer back through a conflated channel so the
 * suspending [CameraAuthorizer.request] can await a callback that fires on the
 * main thread. Conflated rather than buffered: only the most recent answer to a
 * prompt matters, and a stale one must never satisfy the next request.
 */
@Composable
internal fun rememberCameraAuthorizer(): CameraAuthorizer {
    val context = LocalContext.current
    val answers = remember { Channel<Boolean>(Channel.CONFLATED) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        answers.trySend(granted)
    }
    return remember(context) {
        AndroidCameraAuthorizer(context) {
            launcher.launch(Manifest.permission.CAMERA)
            answers.receive()
        }
    }
}
