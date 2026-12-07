package com.deepidv.docs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVLanguage
import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.WorkflowFailure
import com.deepidv.ui.capture.document.CaptureHelpPanel
import com.deepidv.ui.capture.document.CaptureOverlay
import com.deepidv.ui.capture.document.CaptureStage
import com.deepidv.ui.capture.document.DocumentCaptureCopy
import com.deepidv.ui.capture.document.DocumentCaptureModel
import com.deepidv.ui.capture.document.DocumentWindowLayout
import com.deepidv.ui.capture.document.DoneScreen
import com.deepidv.ui.capture.document.FlipScreen
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.capture.face.FaceCaptureOverlay
import com.deepidv.ui.capture.face.faceOval
import com.deepidv.ui.capture.layout.CaptureRoundButton
import com.deepidv.ui.capture.selfie.SelfieCaptureModel
import com.deepidv.ui.capture.selfie.SelfieCaptureOverlay
import com.deepidv.ui.capture.selfie.SelfieGuidance
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.kit.CompletionScreen
import com.deepidv.ui.components.kit.LivenessResultScreen
import com.deepidv.ui.components.kit.PreparingScreen
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.components.kit.SubmittingScreen
import com.deepidv.ui.document.DocumentTypePicker
import com.deepidv.ui.liveness.captureCopy
import com.deepidv.ui.liveness.captureTone
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.reverify.ReVerifyPhase
import com.deepidv.ui.reverify.reVerifyFailure
import com.deepidv.ui.reverify.reVerifyProgress
import com.deepidv.ui.selfie.selfieInstruction
import com.deepidv.ui.theme.DeepIDVAppearance
import com.deepidv.ui.theme.DeepIDVColorScheme
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.theme.DeepIDVThemeProvider
import com.deepidv.ui.theme.ProvideDeepIDVAppearance
import com.deepidv.ui.workflow.WorkflowFlowModel
import com.deepidv.ui.workflow.progressSpec
import com.deepidv.ui.workflow.steps.idRetryScreenCopy
import com.deepidv.ChallengeType

/*
 * The SDK's own screens, each held in one state. Every word comes from the
 * SDK's copy functions and string resources; only the camera's view is drawn
 * here (StandIns.kt).
 */

/** The classifier's id for the Ontario driver's license the pill names. */
private const val ONTARIO_LICENSE = "ca_on_dl"

internal val ontario = ShownDocument(ONTARIO_LICENSE, confirmed = true)
internal val ontarioGuess = ShownDocument(ONTARIO_LICENSE, confirmed = false)

/**
 * The document camera in [stage], drawn as the capture flow draws it: the
 * window laid out on the full edge-to-edge screen, the camera's view behind,
 * and the SDK's [CaptureOverlay] over it, always dark.
 */
@Composable
internal fun DocumentCameraShot(
    stage: CaptureStage,
    type: DocumentType = DocumentType.DRIVERS_LICENSE,
    document: SampleDocument? = SampleDocument.CARD,
    shown: ShownDocument? = null,
    holdProgress: Float = 0f,
    manualShutter: Boolean = false,
    upsideDown: Boolean = false,
    isFinalSide: Boolean = false,
    language: DeepIDVLanguage? = null,
) {
    DeepIDVScreenRoot(language = language) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val density = LocalDensity.current
            val width = constraints.maxWidth.toFloat()
            val height = constraints.maxHeight.toFloat()
            val window = DocumentWindowLayout.window(
                width = width,
                height = height,
                aspect = DocumentWindowLayout.guideAspect(type),
                sideMargin = DocumentWindowLayout.SIDE_MARGIN_DP * density.density,
                centerOffset = DocumentWindowLayout.CENTER_OFFSET_DP * density.density,
            )
            val measurer = rememberTextMeasurer()
            val kind = document ?: SampleDocument.CARD
            val photo = if (stage == CaptureStage.Captured) {
                remember(window) {
                    documentPhoto(window.width.toInt(), window.height.toInt(), kind, measurer, density)
                }
            } else {
                null
            }
            Canvas(Modifier.fillMaxSize()) {
                drawRoom()
                if (document != null) {
                    drawSampleDocument(window.deflate(3.dp.toPx()), document, measurer, upsideDown)
                }
            }
            DeepIDVThemeProvider(forceDark = true) {
                CaptureOverlay(
                    state = DocumentCaptureModel.State(
                        stage = stage,
                        holdProgress = holdProgress,
                        manualShutterVisible = manualShutter,
                        shownDocument = shown,
                    ),
                    copy = DocumentCaptureCopy.lines(
                        stage,
                        DocumentCaptureCopy.Context(type, isBack = false, isFinalSide = isFinalSide),
                    ),
                    window = window,
                    photo = photo,
                    onManualCapture = {},
                    onCancel = {},
                    onHelp = {},
                )
            }
        }
    }
}

/** Turn the card over: the flip screen, in the dark appearance as the iOS shot. */
@Composable
internal fun FlipShot() {
    DarkAppearance {
        DeepIDVScreenRoot {
            FlipScreen(
                DocumentCaptureCopy.lines(
                    CaptureStage.Flip,
                    DocumentCaptureCopy.Context(DocumentType.DRIVERS_LICENSE, isBack = false, isFinalSide = false),
                ),
            )
        }
    }
}

/** The last side is in: the done screen with the captured card. */
@Composable
internal fun DoneShot() {
    DarkAppearance {
        DeepIDVScreenRoot {
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer()
            val aspect = DocumentWindowLayout.guideAspect(DocumentType.DRIVERS_LICENSE)
            val photo = remember { documentPhoto(1200, (1200 / aspect).toInt(), SampleDocument.CARD, measurer, density) }
            DoneScreen(
                DocumentCaptureCopy.lines(
                    CaptureStage.Captured,
                    DocumentCaptureCopy.Context(DocumentType.DRIVERS_LICENSE, isBack = true, isFinalSide = true),
                ),
                photo,
                analyzing = false,
                guideAspect = aspect,
            )
        }
    }
}

/** Camera access off, as the document flow shows it: the screen and its close button. */
@Composable
internal fun PermissionShot() {
    DeepIDVScreenRoot {
        Box(Modifier.fillMaxSize()) {
            CameraPermissionScreen(onOpenSettings = {}, purpose = stringResource(R.string.deepidv_scan_your_id))
            CaptureRoundButton(
                icon = DeepIDVIcons.Close,
                label = stringResource(R.string.deepidv_cancel),
                onClick = {},
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
    }
}

/** The public type picker, as a host shows it. */
@Composable
internal fun PickerShot() {
    DocumentTypePicker(onSelect = {})
}

/**
 * The tips: the camera behind, dimmed as the dialog window dims it, and the
 * panel up from the bottom. The dialog window fits inside the system bars, so
 * the panel sits on the navigation bar rather than under it.
 */
@Composable
internal fun TipsShot() {
    Box(Modifier.fillMaxSize()) {
        DocumentCameraShot(CaptureStage.FindDocument, document = null)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = DIALOG_DIM)))
        DeepIDVScreenRoot {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                CaptureHelpPanel(onDismiss = {})
            }
        }
    }
}

/** The platform dialog theme's background dim. */
private const val DIALOG_DIM = 0.6f

/**
 * The face camera: the room and the person behind the SDK's
 * [FaceCaptureOverlay], on the always-dark face screen.
 */
@Composable
internal fun FaceCameraShot(content: @Composable () -> Unit) {
    DeepIDVScreenRoot(forceDark = true) {
        BoxWithConstraints(Modifier.fillMaxSize().background(DeepIDVTheme.colors.grey.s900)) {
            val density = LocalDensity.current
            val oval = faceOval(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density.density)
            Canvas(Modifier.fillMaxSize()) { drawFaceScene(oval) }
            content()
        }
    }
}

/** A liveness moment: where the face is ([centered], [tooClose]), the ring, and the flash. */
@Composable
internal fun LivenessShot(
    challenge: ChallengeType,
    centered: Boolean,
    progress: Float? = null,
    flashColor: String? = null,
) {
    FaceCameraShot {
        val flashing = flashColor != null
        val words = captureCopy(challenge, centered, tooClose = false, flashing = flashing)
        FaceCaptureOverlay(
            title = words.title,
            subtitle = words.subtitle,
            tone = captureTone(centered, tooClose = false, flashing = flashing),
            progress = if (centered) progress else null,
            flashColor = flashColor,
            onCancel = {},
        )
    }
}

/** A selfie moment: the hint for [guidance], or the photo frozen in the oval once [captured]. */
@Composable
internal fun SelfieShot(guidance: SelfieGuidance?, captured: Boolean = false, manualShutter: Boolean = false) {
    FaceCameraShot {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val oval = faceOval(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density.density)
            val image = if (captured) {
                remember(oval) { selfiePhoto(oval.width.toInt(), oval.height.toInt(), density) }
            } else {
                null
            }
            SelfieCaptureOverlay(
                instruction = selfieInstruction(null),
                state = SelfieCaptureModel.State(
                    guidance = guidance,
                    manualShutterVisible = manualShutter,
                    captured = captured,
                    capturedImage = image,
                ),
                onManualCapture = {},
                onCancel = {},
                onOpenSettings = {},
            )
        }
    }
}

/** A liveness result. */
@Composable
internal fun LivenessResultShot(passed: Boolean) {
    DeepIDVScreenRoot {
        LivenessResultScreen(passed = passed, onRetry = {}, onCancel = {})
    }
}

/** Re-verification's progress screen for [phase]. */
@Composable
internal fun ReVerifyProgressShot(phase: ReVerifyPhase) {
    DeepIDVScreenRoot {
        val progress = reVerifyProgress(phase)!!
        StatusScreen(
            badge = StatusBadge.Working(progress.icon),
            title = progress.title.resolve(),
            message = progress.body.resolve(),
            onClose = if (progress.closes) ({}) else null,
        )
    }
}

/** Re-verification's failure screen when the server can't be reached and a retry is left. */
@Composable
internal fun ReVerifyFailedShot() {
    DeepIDVScreenRoot {
        val failure = reVerifyFailure(DeepIDVException.network("offline"), canRetry = true)
        StatusScreen(
            badge = StatusBadge.Warning,
            title = failure.title.resolve(),
            message = failure.body.resolve(),
            primary = StatusAction(failure.primary.title.resolve()) {},
            secondary = failure.secondary?.let { StatusAction(it.title.resolve()) {} },
            onClose = if (failure.closes) ({}) else null,
        )
    }
}

/** The workflow's first wait, "Preparing your verification". */
@Composable
internal fun PreparingShot() {
    DeepIDVScreenRoot {
        val spec = progressSpec(WorkflowFlowModel.Phase.Creating)!!
        Box(Modifier.fillMaxSize().background(DeepIDVTheme.palette.background)) {
            PreparingScreen(title = stringResource(spec.title), icon = spec.icon, onClose = {})
        }
    }
}

/** The ID step's retry screen for an unreadable ID with two attempts left. */
@Composable
internal fun RetryShot() {
    DeepIDVScreenRoot {
        val failure = WorkflowFailure(
            code = WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
            category = WorkflowFailure.Category.DOCUMENT,
            userAction = WorkflowFailure.UserAction.RETAKE_DOCUMENT,
            isRetryable = true,
            message = "sample",
        )
        val copy = idRetryScreenCopy(failure, attemptsRemaining = 2)
        StatusScreen(
            badge = StatusBadge.Retry,
            title = copy.title.resolve(),
            message = copy.body.resolve(),
            note = copy.note?.resolve(),
            primary = StatusAction(stringResource(R.string.deepidv_try_again)) {},
            secondary = StatusAction(stringResource(R.string.deepidv_cancel)) {},
        )
    }
}

/** "Verifying your identity": the captured card with the selfie on its corner. */
@Composable
internal fun SubmittingShot() {
    DeepIDVScreenRoot {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val aspect = DocumentWindowLayout.guideAspect(DocumentType.DRIVERS_LICENSE)
        val document = remember { documentPhoto(900, (900 / aspect).toInt(), SampleDocument.CARD, measurer, density) }
        val selfie = remember { selfieThumbnail(400, density) }
        SubmittingScreen(document = document, selfie = selfie)
    }
}

/** The thank-you screen that closes a workflow. */
@Composable
internal fun ThankYouShot() {
    DeepIDVScreenRoot {
        CompletionScreen(onDone = {})
    }
}

/** [content] with the dark appearance, for the screens that follow the host's. */
@Composable
internal fun DarkAppearance(content: @Composable () -> Unit) {
    ProvideDeepIDVAppearance(DeepIDVAppearance(colorScheme = DeepIDVColorScheme.DARK), content)
}

/** [content] with the light appearance. */
@Composable
internal fun LightAppearance(content: @Composable () -> Unit) {
    ProvideDeepIDVAppearance(DeepIDVAppearance(colorScheme = DeepIDVColorScheme.LIGHT), content)
}
