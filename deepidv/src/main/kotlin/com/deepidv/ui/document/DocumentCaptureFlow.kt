package com.deepidv.ui.document

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.R
import com.deepidv.ui.capture.camerax.CameraPreview
import com.deepidv.ui.capture.camerax.CameraXController
import com.deepidv.ui.capture.camerax.DocumentCameraSetup
import com.deepidv.ui.capture.document.CAPTURED_PHOTO_MAX_SIDE
import com.deepidv.ui.capture.document.CaptureDiagnostics
import com.deepidv.ui.capture.document.CaptureHelpSheet
import com.deepidv.ui.capture.document.CaptureOverlay
import com.deepidv.ui.capture.document.CaptureScreen
import com.deepidv.ui.capture.document.DetectorDocumentEvaluator
import com.deepidv.ui.capture.document.DocumentCaptureCopy
import com.deepidv.ui.capture.document.DocumentCaptureModel
import com.deepidv.ui.capture.document.DocumentWindowLayout
import com.deepidv.ui.capture.document.DoneScreen
import com.deepidv.ui.capture.document.FlipScreen
import com.deepidv.ui.capture.document.StageHaptics
import com.deepidv.ui.capture.document.captureAnnouncement
import com.deepidv.ui.capture.document.captureScreen
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.document.rememberDecodedPhoto
import com.deepidv.ui.capture.image.AndroidImageCodec
import com.deepidv.ui.capture.image.DocumentStillEncoder
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.capture.layout.CaptureRoundButton
import com.deepidv.ui.capture.layout.instructionDescription
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVThemeProvider
import com.deepidv.ui.workflow.steps.DocumentCaptureRequest
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** How long one capture screen takes to cross-fade into the next (iOS 0.35 s ease-in-out). */
private const val SCREEN_FADE_MILLIS = 350

private const val LOG_TAG = "DeepIDV"

/**
 * How a capture surface plugs the document classifier in: [makeClassifier]
 * builds it in the scope the capture runs in (`null` for none, e.g. once the
 * session's classifier is known to be unavailable), and [usesClassifierRules]
 * says whether the session captures by its rules (ID capture v2).
 */
internal class CaptureClassifierHookup(
    val makeClassifier: (CoroutineScope) -> DocumentClassifying?,
    val usesClassifierRules: Boolean,
)

/** What [DocumentCaptureFlow] is given for one capture request. */
internal data class DocumentFlowArguments(
    val camera: DocumentCamera,
    val showsIntro: Boolean,
    /** `null` when the request has no classifier: the on-device checks only. */
    val classifier: CaptureClassifierHookup?,
)

/** The flow's camera, intro switch and classifier for [request]. */
internal fun documentFlowArguments(request: DocumentCaptureRequest): DocumentFlowArguments =
    DocumentFlowArguments(
        camera = request.camera,
        showsIntro = request.showsIntro,
        classifier = request.classifier?.let { make ->
            CaptureClassifierHookup(make, request.usesClassifierRules)
        },
    )

/**
 * The classifier [hookup] builds in [scope], or `null` when there is none or it
 * cannot be built (a detect client refusing a blank session id, say): the
 * capture then runs on the on-device checks alone rather than failing.
 *
 * A failure here does not change the hookup's `usesClassifierRules`: this
 * capture keeps the rules it was asked with (steady-only, as when the
 * session's classifier 403s mid-scan). Whether later captures drop them is the
 * caller's: the ID step's `IdStepClassifier` catches its own build failures and
 * turns its rules off for the rest of the step, as iOS ties the rules to the
 * session's classifier being usable.
 */
internal fun buildClassifier(hookup: CaptureClassifierHookup?, scope: CoroutineScope): DocumentClassifying? {
    if (hookup == null) return null
    return try {
        hookup.makeClassifier(scope)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Document classifier unavailable; capturing on-device only.", e)
        null
    }
}

/**
 * Advice (when asked for), then the camera, then whatever the caller wants
 * done with the images.
 *
 * The generic parameter is what makes one capture screen serve two products: the
 * standalone scanner turns the images into an OCR result, while the guided flow
 * takes them raw and verifies them later against a selfie. Neither variation
 * reaches the state machine.
 *
 * @param documentCamera the camera the document is photographed with; the
 *   other one opens when the device lacks it.
 * @param complete turns the captured images into the caller's result. Runs after
 *   the last side is taken, with the processing takeover already on screen.
 * @param onResult invoked once, with the result or the reason there is not one.
 * @param showsIntro whether the advice carousel comes first; without it the
 *   camera opens straight away.
 * @param classifier the document classifier for this capture, or `null` for the
 *   on-device checks only. Built once, when the camera opens.
 * @param onFrontCaptured told about every front photo, with what the classifier
 *   made of it (an empty report without one).
 */
@Composable
internal fun <Output> DocumentCaptureFlow(
    documentType: DocumentType,
    documentCamera: DocumentCamera,
    complete: suspend (front: FileInput, back: FileInput?, type: DocumentType) -> Output,
    onResult: (Result<Output>) -> Unit,
    modifier: Modifier = Modifier,
    captureMode: CaptureMode? = null,
    showsIntro: Boolean = false,
    classifier: CaptureClassifierHookup? = null,
    onFrontCaptured: (FrontCaptureReport) -> Unit = {},
) {
    // With the intro, the camera stays shut until the advice has been seen:
    // opening it behind an overlay would burn through the auto-capture timeout
    // on frames nobody was looking at, and offer a manual shutter before the
    // person had aimed. Without it, the camera opens at once (iOS).
    var started by remember { mutableStateOf(!showsIntro) }
    // Backing out of the intro is as much a cancellation as backing out of the
    // camera, and it is reported once: after that, back belongs to the host.
    var cancelledAtIntro by remember { mutableStateOf(false) }
    val latestOnResult by rememberUpdatedState(onResult)

    // Only the camera screen is always dark; the intro and the flip, done and
    // tips screens follow the host's appearance (iOS).
    DeepIDVScreenRoot {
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
                documentCamera = documentCamera,
                captureMode = captureMode,
                classifier = classifier,
                onFrontCaptured = onFrontCaptured,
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
 * the camera is a change to these few lines.
 */
@Composable
private fun <Output> DocumentCaptureStage(
    documentType: DocumentType,
    documentCamera: DocumentCamera,
    captureMode: CaptureMode?,
    classifier: CaptureClassifierHookup?,
    onFrontCaptured: (FrontCaptureReport) -> Unit,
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
    val latestOnFrontCaptured by rememberUpdatedState(onFrontCaptured)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val guideAspect = DocumentWindowLayout.guideAspect(documentType)
        val window = remember(widthPx, heightPx, density, documentType) {
            DocumentWindowLayout.window(
                width = widthPx,
                height = heightPx,
                aspect = guideAspect,
                sideMargin = DocumentWindowLayout.SIDE_MARGIN_DP * density.density,
                centerOffset = DocumentWindowLayout.CENTER_OFFSET_DP * density.density,
            )
        }
        // The controller and the model are remembered without keys on purpose:
        // they belong to one capture, and rebuilding one piece of it mid-capture
        // would leave the other out of step. A new document type or camera is a
        // new capture, so the callers (DocumentScannerScreen,
        // DefaultCaptureSurfaces) key the whole flow on them instead.
        val controller = remember {
            CameraXController(context, lifecycleOwner, document = DocumentCameraSetup(documentCamera))
        }
        val model = remember {
            // Debug-only: `adb shell setprop log.tag.DeepIDV DEBUG` logs each
            // frame's gate state, a few lines a second; off, it costs nothing.
            val diagnostics = CaptureDiagnostics(
                isEnabled = { Log.isLoggable(LOG_TAG, Log.DEBUG) },
                write = { Log.d(LOG_TAG, it) },
            )
            DocumentCaptureModel(
                documentType = documentType,
                captureMode = captureMode,
                controller = controller,
                evaluator = DetectorDocumentEvaluator(diagnostics = diagnostics),
                diagnostics = diagnostics,
                encoder = DocumentStillEncoder(AndroidImageCodec()),
                authorizer = authorizer,
                // Confined to the model's scope, as the model is; the model stops
                // it when the capture ends or the screen goes away.
                classifier = buildClassifier(classifier, scope),
                usesClassifierRules = classifier?.usesClassifierRules == true,
                onFrontCaptured = { report -> latestOnFrontCaptured(report) },
                scope = scope,
                // The edge scan and the photo's crop are real work; they run off
                // the UI thread and only the results come back to it.
                analysisContext = Dispatchers.Default,
                complete = { front, back, type -> latestComplete(front, back, type) },
                onResult = { result -> latestOnResult(result) },
            )
        }
        val state by model.state.collectAsState()

        // The screen stays awake only while a document is still being captured
        // (the selfie screen's pattern): a short screen timeout would otherwise
        // lock the display before the manual shutter's ceiling.
        val view = LocalView.current
        val capturing = !state.finished
        DisposableEffect(view, capturing) {
            if (!capturing) return@DisposableEffect onDispose {}
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }

        LaunchedEffect(model) { model.run() }
        // The model outlives recomposition, so the drawn window (and any resize)
        // has to be pushed to it.
        LaunchedEffect(model, window, widthPx, heightPx) {
            if (widthPx > 0f && heightPx > 0f) {
                model.updateGuide(DocumentWindowLayout.windowGuide(window, widthPx, heightPx))
            }
        }

        val screen = captureScreen(state.stage, model.isFinalSide, state.permissionDenied)
        val copy = DocumentCaptureCopy.lines(state.stage, model.copyContext)
        // Decoded once for both screens that show it: frozen in the camera's
        // window, then framed on the done screen.
        val photo = rememberDecodedPhoto(state.capturedPhoto, CAPTURED_PHOTO_MAX_SIDE)
        val reduceMotion = rememberReduceMotion()
        var showsHelp by remember { mutableStateOf(false) }

        // Above the screen switch, so the last side's success is felt as the
        // done screen replaces the camera.
        StageHaptics(state.stage)

        // The flip and done screens are opaque and cover the preview.
        CameraPreview(controller = controller, modifier = Modifier.matchParentSize())

        Crossfade(
            targetState = screen,
            animationSpec = if (reduceMotion) snap() else tween(SCREEN_FADE_MILLIS, easing = EaseInOut),
            label = "captureScreen",
            modifier = Modifier.matchParentSize(),
        ) { shown ->
            // A screen fading out keeps what it showed last; only the screen
            // coming in follows the capture (no "Analyzing…" under the tick).
            val frame = rememberHeldWhile(shown == screen, ScreenFrame(state, copy, photo))
            when (shown) {
                CaptureScreen.CAMERA -> DeepIDVThemeProvider(forceDark = true) {
                    CaptureOverlay(
                        state = frame.state,
                        copy = frame.copy,
                        window = window,
                        photo = frame.photo,
                        onManualCapture = model::triggerManualCapture,
                        onCancel = if (frame.state.finished) null else model::cancel,
                        onHelp = { showsHelp = true },
                    )
                }
                CaptureScreen.FLIP -> FlipScreen(frame.copy)
                CaptureScreen.DONE ->
                    DoneScreen(frame.copy, frame.photo, analyzing = false, guideAspect = guideAspect)
                CaptureScreen.DONE_ANALYZING ->
                    DoneScreen(frame.copy, frame.photo, analyzing = true, guideAspect = guideAspect)
                CaptureScreen.PERMISSION -> Box(Modifier.fillMaxSize()) {
                    CameraPermissionScreen(
                        onOpenSettings = { openAppSettings(context) },
                        purpose = stringResource(R.string.deepidv_scan_your_id),
                    )
                    if (!frame.state.finished) {
                        CaptureRoundButton(
                            icon = DeepIDVIcons.Close,
                            label = stringResource(R.string.deepidv_cancel),
                            onClick = model::cancel,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                        )
                    }
                }
            }
        }

        // The flow's one polite live region, outside the screen switch so it
        // outlives it: TalkBack speaks each stage's words once, whichever
        // screen shows them, with or without the cross-fade.
        val announcement = captureAnnouncement(screen, copy)
        val spoken = announcement?.let { instructionDescription(it.title.resolve(), it.subtitle?.resolve()) }
        Box(
            Modifier.size(1.dp).clearAndSetSemantics {
                if (spoken != null) {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                }
            },
        )

        if (showsHelp) CaptureHelpSheet(onDismiss = { showsHelp = false })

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

/** What one capture screen draws: the capture's state, the words and the decoded photo. */
private data class ScreenFrame(
    val state: DocumentCaptureModel.State,
    val copy: CaptureCopy,
    val photo: ImageBitmap?,
)

/** [value] while [live]; once not, the last value it had while live. */
@Composable
private fun <T> rememberHeldWhile(live: Boolean, value: T): T {
    val held = remember { arrayOf<Any?>(value) }
    if (live) held[0] = value
    @Suppress("UNCHECKED_CAST")
    return held[0] as T
}
