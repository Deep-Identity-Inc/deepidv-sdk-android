package com.deepidv.ui.liveness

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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.deepidv.ChallengeScript
import com.deepidv.ChallengeType
import com.deepidv.DeepIDVException
import com.deepidv.R
import com.deepidv.ui.capture.camerax.CameraPreview
import com.deepidv.ui.capture.camerax.FaceCameraXController
import com.deepidv.ui.capture.face.FaceCaptureOverlay
import com.deepidv.ui.capture.face.MlKitFaceFrameEvaluator
import com.deepidv.ui.capture.image.JpegStillEncoder
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.theme.DeepIDVTheme
import kotlinx.coroutines.Dispatchers

/** The words for where the check is (iOS `CaptureRunView.copy`). */
internal fun captureCopy(
    challenge: ChallengeType,
    centered: Boolean,
    tooClose: Boolean,
    flashing: Boolean,
): CaptureCopy {
    if (flashing) return copy(R.string.deepidv_hold_still, R.string.deepidv_keep_looking_at_the_screen)
    if (centered) {
        return when (challenge) {
            ChallengeType.FACE_MOVEMENT ->
                copy(R.string.deepidv_slowly_move_closer, R.string.deepidv_keep_your_face_inside_the_oval)
            ChallengeType.FACE_MOVEMENT_AND_LIGHT ->
                copy(R.string.deepidv_hold_still, R.string.deepidv_the_screen_will_flash_a_few_colors)
        }
    }
    if (tooClose) {
        return copy(R.string.deepidv_move_back_a_little, R.string.deepidv_your_whole_face_should_fit_in_the_oval)
    }
    return when (challenge) {
        ChallengeType.FACE_MOVEMENT ->
            copy(R.string.deepidv_position_your_face_in_the_oval, R.string.deepidv_look_straight_at_the_screen)
        ChallengeType.FACE_MOVEMENT_AND_LIGHT -> copy(
            R.string.deepidv_position_your_face_in_the_oval,
            R.string.deepidv_then_hold_still_while_the_screen_flashes_colors,
        )
    }
}

private fun copy(title: Int, subtitle: Int) = CaptureCopy(UiText.Res(title), UiText.Res(subtitle))

/**
 * The oval's colour: white while looking for the face, amber when too close,
 * green once it is in place (iOS `CaptureRunView.tone`).
 */
internal fun captureTone(centered: Boolean, tooClose: Boolean, flashing: Boolean): ProgressTone = when {
    centered || flashing -> ProgressTone.SUCCESS
    tooClose -> ProgressTone.WARNING
    else -> ProgressTone.IDLE
}

/**
 * Whether the camera and the run are on screen. Only while the screen is
 * started: in the background frames stop, and the run's timeouts only fire on
 * frames, so it would hang. Once a result was delivered the surface stays put,
 * so coming back to the app never runs the check a second time.
 */
internal fun captureRunShown(started: Boolean, delivered: Boolean): Boolean = started || delivered

/**
 * The live capture surface for one challenge: the front camera, the oval and
 * its words, and the full-screen colours of the light check. Ported from iOS
 * `CaptureRunView`.
 *
 * Callers key it by attempt (iOS `.id`): the camera and the run are built once
 * per composition. The run is cancelled, and the camera stopped, when this
 * leaves composition or the screen stops (backgrounded, locked); when it starts
 * again a fresh camera runs the same [script] from the framing step, as after a
 * rotation. [onCaptured] or [onError] fires at most once.
 */
@Composable
internal fun CaptureRun(
    script: ChallengeScript,
    onCaptured: (CaptureResult) -> Unit,
    onError: (DeepIDVException) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var delivered by remember { mutableStateOf(false) }

    DeepIDVScreenRoot(forceDark = true) {
        Box(modifier.fillMaxSize().background(DeepIDVTheme.colors.grey.s900)) {
            if (captureRunShown(lifecycleState.isAtLeast(Lifecycle.State.STARTED), delivered)) {
                ActiveCaptureRun(
                    script = script,
                    onCaptured = { delivered = true; onCaptured(it) },
                    onError = { delivered = true; onError(it) },
                    onCancel = onCancel,
                )
            }
        }
    }
}

/** One camera and one run; both end when this leaves composition. */
@Composable
private fun ActiveCaptureRun(
    script: ChallengeScript,
    onCaptured: (CaptureResult) -> Unit,
    onError: (DeepIDVException) -> Unit,
    onCancel: (() -> Unit)?,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val camera = remember { FaceCameraXController(context, lifecycleOwner, lockedFrameRate = 30) }
    val evaluator = remember { MlKitFaceFrameEvaluator() }
    val controller = remember {
        CustomLivenessCaptureController(
            camera = camera,
            evaluator = evaluator,
            encoder = JpegStillEncoder(),
            script = script,
            // ML Kit blocks on its detector: never on Main.
            analysisContext = Dispatchers.Default,
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            // The run's own finally stops the camera too; this covers a run that
            // never got to start. Both are idempotent.
            camera.stop()
            evaluator.close()
        }
    }

    val latestOnCaptured by rememberUpdatedState(onCaptured)
    val latestOnError by rememberUpdatedState(onError)
    LaunchedEffect(controller) {
        val result = try {
            controller.run()
        } catch (e: DeepIDVException) {
            latestOnError(e)
            return@LaunchedEffect
        }
        latestOnCaptured(result)
    }

    val state by controller.state.collectAsState()
    val flashing = state.activeColor != null
    val words = captureCopy(script.challengeType, state.centeringDone, state.tooClose, flashing)
    Box(Modifier.fillMaxSize()) {
        CameraPreview(onAttach = camera::attach, modifier = Modifier.fillMaxSize())
        FaceCaptureOverlay(
            title = words.title,
            subtitle = words.subtitle,
            tone = captureTone(state.centeringDone, state.tooClose, flashing),
            progress = if (state.centeringDone) state.progress.toFloat() else null,
            flashColor = state.activeColor,
            onCancel = onCancel,
        )
    }
}
