package com.deepidv.ui.selfie

import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deepidv.DeepIDVLanguage
import com.deepidv.FileInput
import com.deepidv.ui.capture.camerax.CameraPreview
import com.deepidv.ui.capture.camerax.CameraXController
import com.deepidv.ui.capture.image.JpegStillEncoder
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.capture.selfie.AndroidFaceFrameEvaluator
import com.deepidv.ui.capture.selfie.SelfieCaptureModel
import com.deepidv.ui.capture.selfie.SelfieOverlay
import com.deepidv.ui.components.DeepIDVScreenRoot
import kotlinx.coroutines.Dispatchers

/**
 * Takes a selfie for identity verification.
 *
 * Hands back the image rather than a verdict, and takes no client for the same
 * reason: a selfie on its own is not something the API has an opinion about. Pass
 * the result to [com.deepidv.DeepIDVClient.verifyIdentity] along with a document,
 * or let the guided flow do it.
 *
 * No advice carousel here — the front camera shows the person their own face,
 * which is instruction enough.
 *
 * [onResult] fires exactly once per instance: with the image, with a failure, or
 * with a cancellation when the person backs out. It does not fire if the host
 * simply navigates away.
 *
 * @param onResult invoked once with the captured selfie or the reason there is not one.
 * @param language the language of the screen's text; `null` keeps the enclosing
 *   SDK screen's, else follows the device. Because this screen takes no client,
 *   pass your `DeepIDVConfig.language` here. Setting it per screen (or per
 *   client) is an intentional deviation from iOS, where the last client created
 *   sets the language for every SDK view.
 */
@Composable
fun SelfieCaptureScreen(
    onResult: (Result<FileInput>) -> Unit,
    modifier: Modifier = Modifier,
    language: DeepIDVLanguage? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val authorizer = rememberCameraAuthorizer()
    val scope = rememberCoroutineScope()
    val latestOnResult by rememberUpdatedState(onResult)

    // The one place the selfie path names its concrete camera stack. A better
    // face detector arrives as a different evaluator on this line and nowhere else.
    val controller = remember {
        CameraXController(context, lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA)
    }
    val model = remember {
        SelfieCaptureModel(
            controller = controller,
            evaluator = AndroidFaceFrameEvaluator(),
            encoder = JpegStillEncoder(),
            authorizer = authorizer,
            scope = scope,
            // Face detection is real work per frame; it runs off the UI thread
            // and only the resulting numbers come back to it.
            analysisContext = Dispatchers.Default,
            onResult = { result -> latestOnResult(result) },
        )
    }
    val state by model.state.collectAsState()

    LaunchedEffect(model) { model.run() }

    DeepIDVScreenRoot(language = language, forceDark = true) {
        Box(modifier.fillMaxSize()) {
            CameraPreview(controller = controller, modifier = Modifier.matchParentSize())

            SelfieOverlay(
                instruction = model.instructionText,
                guidance = state.guidance,
                manualShutterVisible = state.manualShutterVisible,
                permissionDenied = state.permissionDenied,
                onManualCapture = model::triggerManualCapture,
                onCancel = model::cancel,
                onOpenSettings = { openAppSettings(context) },
                finished = state.finished,
            )

            // Once the result is out there is nothing left to cancel; back goes
            // to the host, which is the only party that can move on from here.
            BackHandler(enabled = !state.finished) { model.cancel() }

            DisposableEffect(model) {
                onDispose { model.dispose() }
            }
        }
    }
}
