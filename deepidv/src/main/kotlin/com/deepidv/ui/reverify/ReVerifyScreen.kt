package com.deepidv.ui.reverify

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.DeepIDVClient
import com.deepidv.ReVerificationServicing
import com.deepidv.ReVerifyResult
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.mergedTextBlock
import com.deepidv.ui.lifecycle.BindFlowLifecycle
import com.deepidv.ui.lifecycle.FlowHost
import com.deepidv.ui.lifecycle.ResultSink
import com.deepidv.ui.lifecycle.rememberFlowHost
import com.deepidv.ui.liveness.BindCameraAuthorizer
import com.deepidv.ui.liveness.CameraAuthorizerRelay
import com.deepidv.ui.liveness.CaptureRun
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * Re-verifies a returning applicant: one native liveness capture, matched
 * against that user's verified sessions under the workflow. Ported from iOS
 * `makeReVerifyView`.
 *
 * Showing the screen starts the flow. It delivers exactly one result: business
 * outcomes arrive as a success ([ReVerifyResult]); errors, including the screen
 * being removed before an outcome (`CANCELLED`), arrive as a failure. The screen
 * draws nothing once [onResult] fires — remove it and show your own result
 * screen. Its close button, shown while it gets ready and during the face
 * check, ends it with `CANCELLED`.
 *
 * The run survives configuration changes: a rotation mid-upload or mid-decision
 * keeps the same call in flight and never sends it twice. When the screen
 * leaves composition for good (the host navigates away or stops showing it)
 * before an outcome, the run is stopped and [onResult] fires with `CANCELLED`.
 * A rotation never cancels.
 *
 * System back is the screen's exit: while it gets ready, captures, sends or
 * decides, back ends it with `CANCELLED`; on the failure screen it does what
 * Close does and reports that error. Once [onResult] has fired the screen stops
 * handling back, so the next press reaches the host.
 *
 * @param client the client whose credentials and language the flow uses.
 * @param workflowId the workflow the applicant was verified under.
 *   Re-verification must be enabled on it.
 * @param email the applicant's email address in your organization. You supply
 *   it; the screen never asks the applicant for it. Matched case-insensitively,
 *   and leading or trailing whitespace is ignored. A blank email ends the flow
 *   immediately with a `VALIDATION` failure.
 * @param onResult called exactly once, with the outcome or the error.
 */
@Composable
fun ReVerifyScreen(
    client: DeepIDVClient,
    workflowId: String,
    email: String,
    onResult: (Result<ReVerifyResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val host = rememberFlowHost()
    // The model outlives the Activity-scoped permission launcher, so it asks
    // through a relay pointed at this composition's authorizer.
    val authorizer = host.retain("reverify-camera") { CameraAuthorizerRelay() }
    BindCameraAuthorizer(authorizer)
    val run = host.retainReVerifyRun(workflowId, email, authorizer, client::makeReVerificationService)
    BindFlowLifecycle(run.sink, host.stepModels, onResult, run.model::cancel)

    DeepIDVScreenRoot(language = client.config.language) {
        ReVerifyFlow(run.model, modifier)
    }
}

/** A retained re-verification: its model and the sink its one result goes through. */
internal class ReVerifyRun(val sink: ResultSink<ReVerifyResult>, val model: ReVerifyFlowModel)

/**
 * The run for this host, built once with the host's scope: a later call (the
 * composition after a rotation) returns the same one, and [makeService] is
 * not called again. Clearing the host cancels the run.
 */
internal fun FlowHost.retainReVerifyRun(
    workflowId: String,
    email: String,
    authorizer: CameraAuthorizer,
    makeService: () -> ReVerificationServicing,
): ReVerifyRun = retain("reverify") { scope ->
    // One result: re-verify reports exactly once.
    val sink = ResultSink<ReVerifyResult>()
    val model = ReVerifyFlowModel(
        workflowId = workflowId,
        email = email,
        service = makeService(),
        scope = scope,
        cameraAuthorizer = authorizer,
        onResult = sink::deliver,
    )
    cancelOnClear = model::cancel
    ReVerifyRun(sink, model)
}

/** Draws [model]'s phase (iOS `ReVerifyFlowView.content`) and starts it. */
@Composable
internal fun ReVerifyFlow(model: ReVerifyFlowModel, modifier: Modifier = Modifier) {
    val phase by model.phase.collectAsState()
    LaunchedEffect(model) { model.start() }

    val back = reVerifyBack(phase)
    BackHandler(enabled = back != ReVerifyBack.HOST) {
        when (back) {
            ReVerifyBack.CANCEL -> model.cancel()
            ReVerifyBack.DISMISS_FAILURE -> model.dismissFailure()
            ReVerifyBack.HOST -> Unit
        }
    }

    val progress = reVerifyProgress(phase)
    if (progress != null) {
        StatusScreen(
            badge = StatusBadge.Working(progress.icon),
            title = progress.title.resolve(),
            modifier = modifier,
            message = progress.body.resolve(),
            onClose = if (progress.closes) model::cancel else null,
        )
        return
    }

    when (val current = phase) {
        is ReVerifyPhase.Liveness -> LivenessCapture(model, current, modifier)

        // Applicant copy only: the exception's text never reaches the screen.
        is ReVerifyPhase.Failed -> {
            val failure = reVerifyFailure(current.error, model.canRetry)
            val primary = failureAction(model, failure.primary)
            val secondary = failure.secondary?.let { failureAction(model, it) }
            StatusScreen(
                badge = StatusBadge.Warning,
                title = failure.title.resolve(),
                modifier = modifier,
                message = failure.body.resolve(),
                primary = primary,
                secondary = secondary,
                onClose = if (failure.closes) model::dismissFailure else null,
            )
        }

        // onResult has fired; the host removes the screen (iOS Color.clear).
        is ReVerifyPhase.Outcome -> Box(modifier.fillMaxSize())

        // Drawn above as progress screens.
        ReVerifyPhase.Checking, ReVerifyPhase.Uploading, ReVerifyPhase.Deciding -> Unit
    }
}

@Composable
private fun failureAction(model: ReVerifyFlowModel, action: ReVerifyFailureAction): StatusAction {
    val context = LocalContext.current
    val openSettings = { openAppSettings(context) }
    return StatusAction(
        action.title.resolve(),
        when (action) {
            ReVerifyFailureAction.TRY_AGAIN -> model::retry
            ReVerifyFailureAction.CLOSE -> model::dismissFailure
            ReVerifyFailureAction.OPEN_SETTINGS -> openSettings
        },
    )
}

/**
 * The capture for one attempt, with its banner at the bottom. Keyed on the
 * attempt's `livenessSessionId`, so every attempt gets a fresh camera and run
 * even though the phase goes straight back to Liveness.
 */
@Composable
private fun LivenessCapture(model: ReVerifyFlowModel, liveness: ReVerifyPhase.Liveness, modifier: Modifier) {
    val livenessSessionId = liveness.session.livenessSessionId
    Box(modifier.fillMaxSize()) {
        key(livenessSessionId) {
            CaptureRun(
                script = liveness.session.script,
                onCaptured = { model.captured(it, livenessSessionId) },
                onError = { model.captureFailed(it, livenessSessionId) },
                onCancel = model::cancel,
            )
        }
        // At the bottom, clear of the close button and the instruction.
        reVerifyBanner(liveness.guidance, liveness.attemptsRemaining)?.let {
            AttemptBanner(
                it,
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            )
        }
    }
}

/** iOS `attemptBanner`: one merged node, not a live region. */
@Composable
private fun AttemptBanner(banner: ReVerifyBanner, modifier: Modifier = Modifier) {
    val colors = DeepIDVTheme.colors
    val spacing = DeepIDVTheme.spacing
    val typography = DeepIDVTheme.typography
    val shape = RoundedCornerShape(DeepIDVTheme.cardRadius)
    Row(
        modifier
            .padding(spacing.md)
            // As wide as the screen allows, up to 520 dp (iOS `.frame(maxWidth: 520)`).
            .widthIn(max = BannerMaxWidth)
            .fillMaxWidth()
            .clip(shape)
            // No blur (as the capture scrim): a dark translucent fill under iOS's black @ 0.35.
            .background(colors.grey.s900.opacity(BANNER_FILL_OPACITY))
            .background(Color.Black.copy(alpha = BANNER_SHADE_OPACITY))
            .padding(horizontal = spacing.md, vertical = 12.dp)
            .mergedTextBlock(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Image(
            imageVector = DeepIDVIcons.PriorityHigh,
            contentDescription = null,
            colorFilter = ColorFilter.tint(colors.warning),
            modifier = Modifier
                .size(BannerIconSize)
                .alpha(if (banner.guidance == null) 0f else 1f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            banner.guidance?.let {
                BasicText(
                    it.resolve(),
                    style = typography.body(15.sp).copy(fontWeight = FontWeight.Medium, color = colors.grey.s50),
                )
            }
            banner.attempts?.let {
                BasicText(
                    it.resolve(),
                    style = typography.body(13.sp).copy(color = colors.grey.s50.opacity(ATTEMPTS_OPACITY)),
                )
            }
        }
    }
}

/** Keeps the banner readable on tablets and in landscape (iOS `maxContentWidth`). */
private val BannerMaxWidth = 520.dp
private val BannerIconSize = 20.dp
private const val BANNER_FILL_OPACITY = 0.6f
private const val BANNER_SHADE_OPACITY = 0.35f
private const val ATTEMPTS_OPACITY = 0.7f
