package com.deepidv.ui.liveness

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.deepidv.DeepIDVClient
import com.deepidv.FaceLivenessResult
import com.deepidv.R
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.kit.LivenessResultScreen
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.lifecycle.BindFlowLifecycle
import com.deepidv.ui.lifecycle.ResultSink
import com.deepidv.ui.lifecycle.rememberFlowHost
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.workflow.FailureCopy
import com.deepidv.ui.workflow.WorkflowFailureCopy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * Runs the native custom face-liveness check against a verification session
 * your backend created: a camera pre-check, the challenge the server picks
 * (move closer, or move closer while the screen flashes colours), the upload
 * and the verdict. Ported from iOS `CustomFaceLivenessView`.
 *
 * [onResult] fires **once per attempt**. A face the check decides is not live
 * is a *success* with `passed == false`, not an error; the screen then offers
 * Try again, which starts a fresh liveness session and reports again. A
 * refused camera reports `CAMERA_PERMISSION_DENIED` once, and the screen then
 * points the person to Settings.
 *
 * The attempt survives configuration changes: a rotation mid-upload neither
 * creates a second session nor uploads twice (a rotation mid-capture restarts
 * the camera and the challenge for the same session).
 *
 * Deviation from iOS: when the screen leaves composition for good (the host
 * navigates away or stops showing it) while an attempt is in progress, the
 * attempt is stopped — no upload or verdict call outlives the screen — and
 * [onResult] fires with `CANCELLED`. iOS keeps the attempt running. A rotation
 * never cancels.
 *
 * System back while an attempt is in progress also stops it and reports
 * `CANCELLED` once (iOS has no back on this view). The screen then goes blank
 * — no error, no Try again — and stops handling back, so the next back press
 * reaches the host. **Remove the screen when [onResult] reports `CANCELLED`.**
 *
 * @param client the client whose credentials and language the check uses.
 * @param sessionId a verification session your backend created with a custom
 *   face-liveness step.
 * @param onResult invoked once per attempt with the verdict or the reason
 *   there is not one.
 */
@Composable
fun CustomFaceLivenessScreen(
    client: DeepIDVClient,
    sessionId: String,
    onResult: (Result<FaceLivenessResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val host = rememberFlowHost()
    // The model outlives the Activity-scoped permission launcher, so it asks
    // through a relay pointed at this composition's authorizer.
    val authorizer = host.retain("custom-liveness-camera") { CameraAuthorizerRelay() }
    BindCameraAuthorizer(authorizer)
    // One result per attempt: Try again reports again.
    val sink = host.retain("custom-liveness-sink") { ResultSink<FaceLivenessResult>(oneResult = false) }
    val model = host.retain("custom-liveness") { scope ->
        CustomFaceLivenessModel(
            service = client.makeCustomFaceLivenessService(),
            sessionId = sessionId,
            scope = scope,
            authorizer = authorizer,
            onResult = sink::deliver,
        ).also { host.cancelOnClear = it::cancel }
    }
    BindFlowLifecycle(sink, host.stepModels, onResult, model::cancel)

    DeepIDVScreenRoot(language = client.config.language) {
        CustomFaceLivenessFlow(model, modifier)
    }
}

/**
 * Forwards to whichever [CameraAuthorizer] the current composition built, so a
 * model retained across a rotation never asks through a dead launcher.
 *
 * A request made before any composition has pointed the relay waits for one
 * rather than reading as a refusal. A request already forwarded when the target
 * changes keeps waiting on the prompt it raised: the authorizers share their
 * pending prompt across the rotation (see [rememberCameraAuthorizer]), so the
 * answer the new launcher receives resolves it.
 */
internal class CameraAuthorizerRelay : CameraAuthorizer {
    private val current = MutableStateFlow<CameraAuthorizer?>(null)

    var target: CameraAuthorizer?
        get() = current.value
        set(value) {
            current.value = value
        }

    override fun status(): CameraAuthorizationStatus =
        target?.status() ?: CameraAuthorizationStatus.NOT_DETERMINED

    override suspend fun request(): Boolean = current.filterNotNull().first().request()

    /**
     * Unpoints the relay from [authorizer] when it is still the target, so a
     * retained relay never keeps a left composition's Activity reachable. A
     * request made meanwhile waits for the next target, as before any was set.
     */
    fun release(authorizer: CameraAuthorizer) {
        if (current.value === authorizer) current.value = null
    }
}

/**
 * Points [relay] at this composition's authorizer once the composition commits,
 * and releases it when the composition leaves: the authorizer holds the
 * Activity, which must not outlive it through the retained relay.
 */
@Composable
internal fun BindCameraAuthorizer(relay: CameraAuthorizerRelay) {
    val authorizer = rememberCameraAuthorizer()
    SideEffect { relay.target = authorizer }
    DisposableEffect(relay, authorizer) {
        onDispose { relay.release(authorizer) }
    }
}

/**
 * Draws [model]'s state (iOS `CustomFaceLivenessFlowView`). The model is built
 * and retained by the caller, which decides how it is hoisted.
 *
 * @param retryCopy replaces the fixed not-passed copy when the host knows why
 *   the attempt failed; `null` outside a workflow.
 * @param onCancel shows a close button and handles back while an attempt is in
 *   progress; `null` outside a workflow, where back cancels the attempt and
 *   leaves the blank [CustomFaceLivenessModel.State.Cancelled] screen.
 * @param onErrorCancel what the error screen's Cancel button does, in place of
 *   [onCancel]: inside a workflow it ends the step with the real error rather
 *   than `CANCELLED`. `null` falls back to [onCancel].
 */
@Composable
internal fun CustomFaceLivenessFlow(
    model: CustomFaceLivenessModel,
    modifier: Modifier = Modifier,
    retryCopy: FailureCopy? = null,
    onCancel: (() -> Unit)? = null,
    onErrorCancel: (() -> Unit)? = null,
) {
    val state by model.state.collectAsState()
    LaunchedEffect(model) { model.begin() }
    BackHandler(enabled = state.ownsBack) { onCancel?.invoke() ?: model.cancel() }

    when (val current = state) {
        CustomFaceLivenessModel.State.Idle,
        CustomFaceLivenessModel.State.Creating,
        CustomFaceLivenessModel.State.Uploading,
        CustomFaceLivenessModel.State.Fetching,
        -> StatusScreen(
            badge = StatusBadge.Working(DeepIDVIcons.Face),
            title = stringResource(R.string.deepidv_getting_ready),
            modifier = modifier,
            message = stringResource(R.string.deepidv_next_a_quick_check_that_its_really_you),
            onClose = onCancel,
        )

        // A fresh camera and run per session, so Try again never reuses one.
        is CustomFaceLivenessModel.State.Capturing -> key(current.session.livenessSessionId) {
            CaptureRun(
                script = current.session.script,
                onCaptured = { model.submit(it.frames, encodeTimeline(it.timeline), it.clip) },
                onError = model::captureFailed,
                modifier = modifier,
                onCancel = onCancel,
            )
        }

        is CustomFaceLivenessModel.State.Finished -> LivenessResultScreen(
            passed = current.result.passed,
            onRetry = model::retry,
            onCancel = onCancel,
            modifier = modifier,
            retryTitle = retryCopy?.title,
            retryMessage = retryCopy?.body,
        )

        // Applicant copy only: the exception's message is a developer string.
        is CustomFaceLivenessModel.State.Failed -> {
            val copy = WorkflowFailureCopy.error(current.error)
            val cancel = stringResource(R.string.deepidv_cancel)
            StatusScreen(
                badge = StatusBadge.Warning,
                title = copy.title.resolve(),
                modifier = modifier,
                message = copy.body.resolve(),
                primary = StatusAction(stringResource(R.string.deepidv_try_again), model::retry),
                secondary = (onErrorCancel ?: onCancel)?.let { StatusAction(cancel, it) },
            )
        }

        // Back already reported CANCELLED and the host is expected to remove
        // the screen: nothing to read, nothing to retry, and back is the host's.
        CustomFaceLivenessModel.State.Cancelled ->
            DeepIDVScreenRoot(forceDark = true) {
                Box(modifier.fillMaxSize().background(DeepIDVTheme.colors.grey.s900))
            }

        CustomFaceLivenessModel.State.PermissionDenied -> {
            val context = LocalContext.current
            DeepIDVScreenRoot(forceDark = true) {
                CameraPermissionScreen(
                    onOpenSettings = { openAppSettings(context) },
                    modifier = modifier,
                    purpose = stringResource(R.string.deepidv_check_that_its_really_you),
                )
            }
        }
    }
}
