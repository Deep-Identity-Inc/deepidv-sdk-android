package com.deepidv.ui.selfie

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.deepidv.DeepIDVLanguage
import com.deepidv.FileInput
import com.deepidv.R
import com.deepidv.ui.capture.camerax.CameraPreview
import com.deepidv.ui.capture.camerax.FaceCameraXController
import com.deepidv.ui.capture.face.MlKitFaceFrameEvaluator
import com.deepidv.ui.capture.image.JpegStillEncoder
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.capture.selfie.SelfieCaptureModel
import com.deepidv.ui.capture.selfie.SelfieCaptureOverlay
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.theme.DeepIDVTheme
import kotlinx.coroutines.Dispatchers

/** The longest edge, in pixels, the photo frozen in the oval is decoded to at most. */
private const val PREVIEW_MAX_EDGE = 1024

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
 * simply navigates away. Once the photo is taken it is held in the oval, with a
 * tick, for about 900 ms before [onResult] receives it; backing out during that
 * hold reports a cancellation instead.
 *
 * The camera runs only while the screen is visible. If the app goes to the
 * background before a result, the capture is abandoned without reporting
 * anything and starts over when the person comes back.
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
    SelfieCaptureFlow(onResult = onResult, modifier = modifier, language = language)
}

/**
 * The subtitle while no face is found (iOS `SelfieCaptureFlowView`): a step that
 * accepts only a front-facing photo asks the person to look straight at the
 * camera; otherwise it says the photo is taken on its own.
 */
internal fun selfieInstruction(faceFrontPhotoOnly: Boolean?): UiText = UiText.Res(
    if (faceFrontPhotoOnly == true) {
        R.string.deepidv_look_straight_at_the_camera
    } else {
        R.string.deepidv_the_photo_will_be_taken_automatically
    },
)

/**
 * The live selfie surface: the front camera, ML Kit framing and the face oval.
 * Ported from iOS `SelfieCaptureFlowView`.
 *
 * The camera and the capture run only while the screen is started: in the
 * background they are torn down (camera stopped, detector closed), and when the
 * screen starts again a fresh camera begins a fresh capture, so the exposure
 * warm-up is waited out again. Once a result was delivered the surface stays
 * put, so coming back to the app never takes a second selfie. Leaving
 * composition reports nothing. [onResult] fires at most once.
 */
@Composable
internal fun SelfieCaptureFlow(
    onResult: (Result<FileInput>) -> Unit,
    modifier: Modifier = Modifier,
    faceFrontPhotoOnly: Boolean? = null,
    /** The screen's language; `null` keeps the enclosing SDK screen's, else the device's. */
    language: DeepIDVLanguage? = null,
) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var delivered by remember { mutableStateOf(false) }
    val latestOnResult by rememberUpdatedState(onResult)

    DeepIDVScreenRoot(language = language, forceDark = true) {
        Box(modifier.fillMaxSize().background(DeepIDVTheme.colors.grey.s900)) {
            if (lifecycleState.isAtLeast(Lifecycle.State.STARTED) || delivered) {
                ActiveSelfieCapture(
                    instruction = selfieInstruction(faceFrontPhotoOnly),
                    onResult = { result ->
                        delivered = true
                        latestOnResult(result)
                    },
                )
            }
        }
    }
}

/** One camera, one detector and one capture; all end when this leaves composition. */
@Composable
private fun ActiveSelfieCapture(instruction: UiText, onResult: (Result<FileInput>) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val authorizer = rememberCameraAuthorizer()
    val scope = rememberCoroutineScope()
    val latestOnResult by rememberUpdatedState(onResult)

    val camera = remember { FaceCameraXController(context, lifecycleOwner, lockedFrameRate = null) }
    val evaluator = remember { MlKitFaceFrameEvaluator() }
    val model = remember {
        SelfieCaptureModel(
            controller = camera,
            evaluator = evaluator,
            encoder = JpegStillEncoder(),
            authorizer = authorizer,
            scope = scope,
            // ML Kit blocks on its detector, and decoding is image work: never on Main.
            analysisContext = Dispatchers.Default,
            previewDecoder = ::decodeSelfiePreview,
            onResult = { result -> latestOnResult(result) },
        )
    }
    DisposableEffect(model) {
        onDispose {
            // Reports nothing: leaving is not cancelling. Stops the camera too.
            model.dispose()
            evaluator.close()
        }
    }
    LaunchedEffect(model) { model.run() }

    val state by model.state.collectAsState()

    // The screen stays awake only while a selfie is still being taken.
    val view = LocalView.current
    val capturing = !state.finished
    DisposableEffect(view, capturing) {
        if (!capturing) return@DisposableEffect onDispose {}
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    Box(Modifier.fillMaxSize()) {
        CameraPreview(onAttach = camera::attach, modifier = Modifier.fillMaxSize())
        SelfieCaptureOverlay(
            instruction = instruction,
            state = state,
            onManualCapture = model::triggerManualCapture,
            onCancel = model::cancel,
            onOpenSettings = { openAppSettings(context) },
        )
    }

    // Once the result is out there is nothing left to cancel; back goes to the
    // host, which is the only party that can move on from here.
    BackHandler(enabled = !state.finished) { model.cancel() }
}

/**
 * The selfie decoded for the frozen oval, subsampled so its longer edge is at
 * most [PREVIEW_MAX_EDGE] px. `null` when it cannot be decoded: the oval then
 * freezes without the photo. The encoder always hands back bytes.
 */
private fun decodeSelfiePreview(image: FileInput): ImageBitmap? {
    val bytes = (image as? FileInput.Bytes)?.bytes ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > PREVIEW_MAX_EDGE) sampleSize *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
