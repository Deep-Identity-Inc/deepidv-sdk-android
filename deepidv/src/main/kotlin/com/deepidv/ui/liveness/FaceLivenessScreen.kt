@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness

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
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.liveness.amplify.LivenessDetectorHost
import com.deepidv.ui.theme.DeepIDVThemeProvider
import kotlinx.coroutines.CancellationException

/**
 * Runs a face liveness check: a short on-device challenge that tells a real face
 * from a photograph or a screen.
 *
 * The check needs no AWS setup in your app. The SDK opens a session through the
 * deepidv API, which vends the short-lived credentials the challenge streams
 * with, and reads the verdict back the same way.
 *
 * A check that runs to completion and decides the face was **not** live is a
 * success carrying `passed == false`, not a failure. [onResult] fails only when
 * there is no verdict at all — camera access refused, the person backed out, or
 * the session or the provider broke.
 *
 * [onResult] fires at most once per attempt. Offering "Try again" after a
 * failure re-arms it, and each attempt opens a session of its own.
 *
 * The host must declare `android.permission.CAMERA` in its manifest.
 *
 * @param client the configured SDK client.
 * @param confidenceThreshold the score, 1–100, the check must reach to pass.
 *   Leave it `null` to use the server's default of 80. Anything outside the
 *   range fails as a validation error before a session is opened.
 * @param onResult invoked once with the verdict or the reason there is not one.
 */
@Composable
fun FaceLivenessScreen(
    client: DeepIDVClient,
    confidenceThreshold: Int? = null,
    onResult: (Result<FaceLivenessResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    FaceLivenessFlowScreen(
        client = client,
        confidenceThreshold = confidenceThreshold,
        onProceed = null,
        onResult = onResult,
        modifier = modifier,
    )
}

/**
 * The same screen, with somewhere to go next.
 *
 * [onProceed] is what turns a not-live verdict into a choice rather than a dead
 * end: the guided flow passes one so the person can carry on with a `passed`
 * of `false` recorded against them, and the standalone screen does not, because
 * there is nowhere for it to carry on to.
 */
@Composable
internal fun FaceLivenessFlowScreen(
    client: DeepIDVClient,
    confidenceThreshold: Int?,
    onProceed: ((FaceLivenessResult) -> Unit)?,
    onResult: (Result<FaceLivenessResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val authorizer = rememberCameraAuthorizer()
    val scope = rememberCoroutineScope()
    val latestClient by rememberUpdatedState(client)
    val latestOnResult by rememberUpdatedState(onResult)
    val latestOnProceed by rememberUpdatedState(onProceed)

    val model = remember {
        FaceLivenessModel(
            scope = scope,
            createSession = { latestClient.createLivenessSession() },
            fetchResult = { id -> latestClient.fetchLivenessResult(id, confidenceThreshold) },
            confidenceThreshold = confidenceThreshold,
            onResult = { result -> latestOnResult(result) },
        )
    }
    val state by model.state.collectAsState()
    var permissionDenied by remember { mutableStateOf(false) }

    // Access is settled before anything is opened. Sessions cost a credit and
    // expire in minutes, so one minted for someone who then refuses the camera
    // is spent on nothing.
    LaunchedEffect(model) {
        val granted = when (authorizer.status()) {
            CameraAuthorizationStatus.AUTHORIZED -> true
            // A prompt that fails is treated as a refusal, as the capture screens
            // do: the person was not asked, so the check cannot run, and that has
            // to surface as a result rather than die inside this effect.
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
            // Reported straight out rather than through the model: the check
            // never started, so there is no attempt for it to be the outcome of.
            permissionDenied = true
            latestOnResult(
                Result.failure(
                    DeepIDVException.cameraPermissionDenied(
                        "Camera access is required for the liveness check.",
                    ),
                ),
            )
        }
    }

    DeepIDVThemeProvider {
        Box(modifier.fillMaxSize()) {
            if (permissionDenied) {
                LivenessPermissionDenied(onOpenSettings = { openAppSettings(context) })
            } else {
                when (val current = state) {
                    FaceLivenessModel.State.Idle,
                    FaceLivenessModel.State.Creating,
                    FaceLivenessModel.State.Fetching,
                    -> LivenessLoading(message = "Preparing your liveness check…")

                    is FaceLivenessModel.State.Presenting -> LivenessDetectorHost(
                        session = current.session,
                        onComplete = { model.handleCompletion(Result.success(Unit)) },
                        onError = { error -> model.handleCompletion(Result.failure(error)) },
                    )

                    is FaceLivenessModel.State.Finished -> LivenessOutcome(
                        result = current.result,
                        onRetry = model::retry,
                        onProceed = latestOnProceed?.let { proceed -> { proceed(current.result) } },
                    )

                    is FaceLivenessModel.State.Failed -> {
                        // Someone who has just backed out is not asking to go
                        // again; the screen is done and back belongs to the host.
                        val cancelled = current.error.kind == DeepIDVException.Kind.CANCELLED
                        LivenessFailure(
                            message = current.error.message,
                            onRetry = if (cancelled) null else model::retry,
                        )
                    }
                }
            }

            // Once a result is out there is nothing left to cancel, so back stops
            // being ours and reaches the host — which is the only party that can
            // move on from here. There is no close button of our own: during the
            // challenge the detector has its own, and it arrives as a cancellation.
            BackHandler(enabled = !permissionDenied && !state.isTerminal) { model.cancel() }
        }
    }
}
