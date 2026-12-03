package com.deepidv.ui.document

import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.capture.camerax.CameraPreview
import com.deepidv.ui.capture.camerax.CameraXController
import com.deepidv.ui.capture.document.CaptureOverlay
import com.deepidv.ui.capture.document.DetectorDocumentEvaluator
import com.deepidv.ui.capture.document.DocumentCaptureCopy
import com.deepidv.ui.capture.document.DocumentCaptureModel
import com.deepidv.ui.capture.document.documentGuideRect
import com.deepidv.ui.capture.image.AndroidImageCodec
import com.deepidv.ui.capture.image.DocumentStillEncoder
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import kotlinx.coroutines.Dispatchers

/**
 * Advice, then the camera, then whatever the caller wants done with the images.
 *
 * The generic parameter is what makes one capture screen serve two products: the
 * standalone scanner turns the images into an OCR result, while the guided flow
 * takes them raw and verifies them later against a selfie. Neither variation
 * reaches the state machine.
 *
 * @param complete turns the captured images into the caller's result. Runs after
 *   the last side is taken, with the processing takeover already on screen.
 * @param onResult invoked once, with the result or the reason there is not one.
 */
@Composable
internal fun <Output> DocumentCaptureFlow(
    documentType: DocumentType,
    complete: suspend (front: FileInput, back: FileInput?, type: DocumentType) -> Output,
    onResult: (Result<Output>) -> Unit,
    modifier: Modifier = Modifier,
    captureMode: CaptureMode? = null,
) {
    // The camera stays shut until the advice has been seen: opening it behind an
    // overlay would burn through the auto-capture timeout on frames nobody was
    // looking at, and offer a manual shutter before the person had aimed.
    var started by remember { mutableStateOf(false) }
    // Backing out of the intro is as much a cancellation as backing out of the
    // camera, and it is reported once: after that, back belongs to the host.
    var cancelledAtIntro by remember { mutableStateOf(false) }
    val latestOnResult by rememberUpdatedState(onResult)

    DeepIDVScreenRoot(forceDark = true) {
        if (!started) {
            BackHandler(enabled = !cancelledAtIntro) {
                cancelledAtIntro = true
                latestOnResult(
                    Result.failure(DeepIDVException.cancelled("Document scanning was cancelled.")),
                )
            }
            DocumentScanIntro(onStart = { if (!cancelledAtIntro) started = true }, modifier = modifier)
        } else {
            DocumentCaptureStage(
                documentType = documentType,
                captureMode = captureMode,
                complete = complete,
                onResult = onResult,
                modifier = modifier,
            )
        }
    }
}

/**
 * The live half of the flow, and the one place the concrete camera stack is
 * named. Everything below this takes an interface, so replacing the evaluator or
 * the camera is a change to these five lines.
 */
@Composable
private fun <Output> DocumentCaptureStage(
    documentType: DocumentType,
    captureMode: CaptureMode?,
    complete: suspend (front: FileInput, back: FileInput?, type: DocumentType) -> Output,
    onResult: (Result<Output>) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val authorizer = rememberCameraAuthorizer()
    val scope = rememberCoroutineScope()

    // The model is built once and outlives recomposition, so it must not close
    // over a stale callback if the host passes a new lambda on the way through.
    val latestComplete by rememberUpdatedState(complete)
    val latestOnResult by rememberUpdatedState(onResult)

    val inset = DeepIDVTheme.spacing.lg

    BoxWithConstraints(modifier.fillMaxSize()) {
        val guide = remember(maxWidth, maxHeight, inset) {
            with(density) {
                documentGuideRect(maxWidth.toPx(), maxHeight.toPx(), inset.toPx())
            }
        }
        val controller = remember {
            CameraXController(context, lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA)
        }
        val model = remember {
            DocumentCaptureModel(
                documentType = documentType,
                captureMode = captureMode,
                controller = controller,
                evaluator = DetectorDocumentEvaluator(),
                encoder = DocumentStillEncoder(AndroidImageCodec()),
                authorizer = authorizer,
                scope = scope,
                // The edge scan and the photo's crop are real work; they run off
                // the UI thread and only the results come back to it.
                analysisContext = Dispatchers.Default,
                complete = { front, back, type -> latestComplete(front, back, type) },
                onResult = { result -> latestOnResult(result) },
            )
        }
        val state by model.state.collectAsState()

        LaunchedEffect(model) { model.run() }
        // The model outlives recomposition, so the drawn frame (and any resize)
        // has to be pushed to it.
        LaunchedEffect(model, guide) { model.updateGuide(guide) }

        CameraPreview(controller = controller, modifier = Modifier.matchParentSize())

        CaptureOverlay(
            instruction = DocumentCaptureCopy.lines(state.stage, model.copyContext).title.resolve(),
            guidance = state.guidance,
            manualShutterVisible = state.manualShutterVisible,
            isProcessing = state.phase == DocumentCaptureModel.Phase.PROCESSING,
            permissionDenied = state.permissionDenied,
            sideLabel = null,
            sideCaptured = state.showSideCaptured,
            holdProgress = state.holdProgress,
            onManualCapture = model::triggerManualCapture,
            onCancel = model::cancel,
            onOpenSettings = { openAppSettings(context) },
            finished = state.finished,
        )

        // Once the result is out there is nothing left to cancel; back goes to
        // the host, which is the only party that can move on from here.
        BackHandler(enabled = !state.finished) { model.cancel() }

        // Leaving composition is the host navigating away, not the person
        // cancelling: shut the camera down and report nothing, because nobody is
        // listening for a result any more.
        DisposableEffect(model) {
            onDispose { model.dispose() }
        }
    }
}
