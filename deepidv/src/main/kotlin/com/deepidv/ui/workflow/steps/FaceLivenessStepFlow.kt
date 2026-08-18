@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.StepRequirements
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.liveness.amplify.LivenessDetectorHost
import com.deepidv.ui.workflow.WorkflowLoading
import com.deepidv.ui.workflow.WorkflowPermissionDenied
import com.deepidv.ui.workflow.WorkflowStepContext
import com.deepidv.ui.workflow.WorkflowStepRetry
import kotlinx.coroutines.CancellationException

/**
 * The liveness step on screen: the same detector the standalone check uses,
 * pointed at a session the step endpoint minted rather than one from the
 * standalone endpoints.
 *
 * [requirements] is informational. The challenge and the threshold the attempt is
 * scored against are both decided by the server that issued the session, so
 * nothing here reads them.
 */
@Composable
internal fun FaceLivenessStepFlow(
    context: WorkflowStepContext,
    requirements: StepRequirements.FaceLiveness,
    modifier: Modifier = Modifier,
) {
    val androidContext = LocalContext.current
    val authorizer = rememberCameraAuthorizer()
    val scope = rememberCoroutineScope()
    val latestContext by rememberUpdatedState(context)

    val model = remember {
        FaceLivenessStepModel(
            scope = scope,
            startStep = { latestContext.client.startFaceLivenessStep(latestContext.sessionId) },
            completeStep = { latestContext.client.completeFaceLivenessStep(latestContext.sessionId) },
            initialAttemptsRemaining = context.attemptsRemaining,
            onCompleted = { outcome -> latestContext.onStepCompleted(outcome) },
            onFailed = { error -> latestContext.onStepFailed(error) },
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }

    // Access is settled before anything is minted. Sessions are single-use and
    // spend an attempt, so one issued to someone who then refuses the camera is
    // spent on nothing.
    LaunchedEffect(model) {
        latestContext.registerCancellation { model.cancel() }
        val granted = when (authorizer.status()) {
            CameraAuthorizationStatus.AUTHORIZED -> true
            // A prompt that fails is treated as a refusal, as the capture screens
            // do: the person was not asked, so the step cannot run, and that has
            // to surface as an outcome rather than die inside this effect.
            CameraAuthorizationStatus.NOT_DETERMINED -> try {
                authorizer.request()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }

            CameraAuthorizationStatus.DENIED -> false
        }
        if (granted) {
            model.start()
        } else {
            permissionDenied = true
            latestContext.onStepFailed(
                DeepIDVException.cameraPermissionDenied(
                    "Camera access is required for the liveness check.",
                ),
            )
        }
    }

    val state by model.state.collectAsState()

    Box(modifier.fillMaxSize()) {
        if (permissionDenied) {
            // The run is already ending; this stays on screen until the host
            // moves on, so the person can see why and where to fix it.
            WorkflowPermissionDenied(onOpenSettings = { openAppSettings(androidContext) })
        } else {
            when (val current = state) {
                FaceLivenessStepModel.State.Idle,
                FaceLivenessStepModel.State.Starting,
                -> WorkflowLoading(message = "Preparing your liveness check…")

                is FaceLivenessStepModel.State.Presenting -> LivenessDetectorHost(
                    session = current.session,
                    onComplete = { model.detectorCompleted(Result.success(Unit)) },
                    onError = { error -> model.detectorCompleted(Result.failure(error)) },
                )

                FaceLivenessStepModel.State.Completing ->
                    WorkflowLoading(message = "Checking your liveness result…")

                is FaceLivenessStepModel.State.Retry -> WorkflowStepRetry(
                    title = "We couldn't confirm you're live",
                    message = current.message,
                    attemptsRemaining = current.attemptsRemaining,
                    // Every attempt needs a session of its own, so going
                    // again starts from the beginning of the step.
                    onRetry = model::retry,
                    onCancel = model::cancel,
                )

                FaceLivenessStepModel.State.Finished -> Unit
            }
        }

        // Back is the step's own for as long as the step is on screen — the
        // outer screen leaves it alone during a step. That includes the
        // challenge itself: the detector has a close button of its own, which
        // arrives as a cancellation, but no back handling, so back is taken here
        // exactly as the standalone liveness screen takes it. Once permission
        // has been refused the run is already ending and back is the host's.
        BackHandler(
            enabled = !permissionDenied && state != FaceLivenessStepModel.State.Finished,
        ) {
            model.cancel()
        }
    }
}
