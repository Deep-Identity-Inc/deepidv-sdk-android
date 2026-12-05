package com.deepidv.ui.capture.permission

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

/**
 * The camera prompt that is up, and whether one was declined — kept outside the
 * composition so both survive a configuration change.
 *
 * A rotation while the system dialog is showing rebuilds the screen, and the
 * platform hands the answer to the *new* composition's launcher. Whoever asked
 * before the rotation (a model retained across it, or the rebuilt model asking
 * again) must still get that answer, and nobody may raise a second prompt while
 * the first is up — the platform refuses a concurrent request on the spot,
 * which would read as a refusal. So the pending answer lives here, not in the
 * launcher: [request] joins the prompt already up or raises one, and [answer]
 * — called by whichever launcher receives the result — resolves it.
 *
 * Main thread only, like the launchers that call it.
 */
internal class CameraPermissionPrompt {

    private var pending: CompletableDeferred<Boolean>? = null

    /** Whether a prompt raised through this holder was declined. */
    var declined: Boolean = false
        private set

    /**
     * Waits for the answer to the prompt that is up, raising one with [launch]
     * if none is. A caller cancelled while waiting leaves the prompt pending
     * for the next caller.
     */
    suspend fun request(launch: () -> Unit): Boolean {
        val answer = pending ?: CompletableDeferred<Boolean>().also { created ->
            pending = created
            try {
                launch()
            } catch (t: Throwable) {
                pending = null
                throw t
            }
        }
        return answer.await()
    }

    /**
     * The platform's answer to the prompt that is up. An answer with no prompt
     * up is dropped: a stale answer must never satisfy the next request.
     */
    fun answer(granted: Boolean) {
        val current = pending ?: return
        pending = null
        if (!granted) declined = true
        current.complete(granted)
    }
}

/** Keeps a screen's [CameraPermissionPrompt] across configuration changes. */
internal class CameraPermissionHolder : ViewModel() {
    val prompt = CameraPermissionPrompt()
}

/**
 * The real permission check, backed by the platform.
 *
 * Android reports only two things directly: granted, or not granted. It offers
 * no way to tell "has not been asked" from "was refused for good" without an
 * Activity in hand, so this remembers the answer to its own prompt (in
 * [prompt], which outlives a rotation): before one has been declined the state
 * reads as undecided, and afterwards as denied. That is the distinction a
 * capture screen actually acts on — whether prompting again is worth doing, or
 * whether it should send the person to Settings.
 *
 * [launch] is supplied by the composable that owns the launcher, because
 * requesting a permission is something only a composition can start.
 */
internal class AndroidCameraAuthorizer(
    private val isGranted: () -> Boolean,
    private val prompt: CameraPermissionPrompt,
    private val launch: () -> Unit,
) : CameraAuthorizer {

    override fun status(): CameraAuthorizationStatus = when {
        isGranted() -> CameraAuthorizationStatus.AUTHORIZED
        prompt.declined -> CameraAuthorizationStatus.DENIED
        else -> CameraAuthorizationStatus.NOT_DETERMINED
    }

    override suspend fun request(): Boolean = prompt.request(launch)
}

/**
 * Builds an authorizer wired to a permission launcher for the current screen.
 *
 * The pending prompt is kept in a [CameraPermissionHolder] keyed by a saveable
 * id, so a rotation while the dialog is up finds it again: the answer the
 * rebuilt launcher receives resolves the request made before the rotation, and
 * the rebuilt screen never raises a second prompt over the first. Without a
 * [LocalViewModelStoreOwner] the prompt survives recomposition only.
 */
@Composable
internal fun rememberCameraAuthorizer(): CameraAuthorizer {
    val context = LocalContext.current
    val key = rememberSaveable { "deepidv-camera-permission-" + UUID.randomUUID() }
    val prompt = if (LocalViewModelStoreOwner.current != null) {
        viewModel(key = key) { CameraPermissionHolder() }.prompt
    } else {
        remember { CameraPermissionPrompt() }
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        prompt.answer(granted)
    }
    return remember(context, prompt, launcher) {
        AndroidCameraAuthorizer(
            isGranted = {
                context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            },
            prompt = prompt,
        ) { launcher.launch(Manifest.permission.CAMERA) }
    }
}
