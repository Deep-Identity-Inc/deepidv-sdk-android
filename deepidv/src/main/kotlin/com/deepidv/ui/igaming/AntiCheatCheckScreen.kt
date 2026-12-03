package com.deepidv.ui.igaming

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVClient
import com.deepidv.FileInput
import com.deepidv.ui.capture.permission.openAppSettings
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.lifecycle.BindFlowLifecycle
import com.deepidv.ui.lifecycle.FlowHost
import com.deepidv.ui.lifecycle.ResultSink
import com.deepidv.ui.lifecycle.rememberFlowHost
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.selfie.SelfieCaptureFlow

/**
 * The anti-cheat face check: captures a face photo (reusing the selfie
 * capture) and runs the iGaming anti-cheat check — face dedup ("has this face
 * already signed up?") plus self-exclusion. Ported from iOS
 * `AntiCheatCheckView`. A refused camera ends the capture, and the failure
 * screen then offers Settings before Try again rather than looping on a
 * capture that is refused at once.
 *
 * [sessionId] references an existing verification session created by your
 * backend via `POST /v1/sessions` (the SDK never creates sessions). The verdict
 * is reported through [onResult] for the host to act on — a duplicate is a
 * *success*, not an error; the endpoint is fail-soft (see [AntiCheatResult]).
 *
 * [onResult] fires **once per attempt**: with the verdict, or with the reason
 * there is not one (the capture was cancelled, the camera refused, the call
 * failed). Try again starts a fresh capture, which reports again.
 *
 * The check survives configuration changes: a rotation while checking keeps
 * the same call in flight and never sends it twice (a rotation mid-capture
 * restarts the camera for the same attempt).
 *
 * Deviation from iOS: when the screen leaves composition for good (the host
 * navigates away or stops showing it) before the attempt has reported —
 * during the capture or while the photo is being checked — the attempt is
 * stopped and [onResult] fires with `CANCELLED`, once; a late verdict is
 * dropped. iOS reports nothing then. System back while checking does the same.
 * The screen then goes blank and stops handling back, so the next back press
 * reaches the host. **Remove the screen when [onResult] reports `CANCELLED`.**
 * A rotation never cancels. While capturing, back belongs to the capture,
 * whose cancel arrives as a `CANCELLED` failure with Try again on screen, as on
 * iOS.
 *
 * @param client the client whose credentials and language the check uses.
 * @param sessionId a verification session your backend created.
 * @param deviceFingerprint an optional device fingerprint sent with the check.
 * @param onResult invoked once per attempt with the verdict or the error.
 */
// The parameters follow iOS's AntiCheatCheckView (deviceFingerprint before
// onResult), with the modifier last, so the optional modifier comes after it.
@Suppress("ModifierParameter")
@Composable
fun AntiCheatCheckScreen(
    client: DeepIDVClient,
    sessionId: String,
    deviceFingerprint: String? = null,
    onResult: (Result<AntiCheatResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val host = rememberFlowHost()
    val run = host.retainAntiCheatRun { image -> client.checkAntiCheat(sessionId, image, deviceFingerprint) }
    BindFlowLifecycle(run.sink, host.stepModels, onResult, run.model::cancel)

    DeepIDVScreenRoot(language = client.config.language) {
        AntiCheatFlow(run.model, modifier)
    }
}

/** A retained anti-cheat check: its model and the sink its results go through. */
internal class AntiCheatRun(val sink: ResultSink<AntiCheatResult>, val model: AntiCheatModel)

/**
 * The run for this host, built once with the host's scope: a later call (the
 * composition after a rotation) returns the same one, and [check] is not
 * captured again. Clearing the host cancels a running check.
 */
internal fun FlowHost.retainAntiCheatRun(check: suspend (FileInput) -> AntiCheatResult): AntiCheatRun {
    // One result per attempt: Try again reports again.
    val sink = retain("anti-cheat-sink") { ResultSink<AntiCheatResult>(oneResult = false) }
    val model = retain("anti-cheat") { scope ->
        AntiCheatModel(scope = scope, check = check, onResult = sink::deliver)
            .also { cancelOnClear = it::cancel }
    }
    return AntiCheatRun(sink, model)
}

/** Draws [model]'s state (iOS `AntiCheatFlowView`) and starts it. */
@Composable
internal fun AntiCheatFlow(model: AntiCheatModel, modifier: Modifier = Modifier) {
    val state by model.state.collectAsState()
    LaunchedEffect(model) { model.start() }
    BackHandler(enabled = state.ownsBack) { model.cancel() }

    // Bumped by Try again, so every attempt gets a fresh camera.
    var attempt by remember { mutableIntStateOf(0) }
    val retry = {
        attempt++
        model.retry()
    }

    when (val screen = antiCheatScreen(state)) {
        // The capture owns its permission prompt and its cancel; both arrive
        // as failures, which the failure screen re-surfaces.
        AntiCheatScreen.Capture -> key(attempt) {
            SelfieCaptureFlow(
                onResult = { result ->
                    result.fold(onSuccess = model::imageCaptured, onFailure = { model.captureFailed(selfieFailure(it)) })
                },
                modifier = modifier,
            )
        }

        is AntiCheatScreen.Status -> {
            val context = LocalContext.current
            val openSettings = { openAppSettings(context) }
            val action = { it: AntiCheatAction ->
                when (it) {
                    AntiCheatAction.OPEN_SETTINGS -> openSettings
                    AntiCheatAction.TRY_AGAIN -> retry
                }
            }
            StatusScreen(
                badge = screen.badge,
                title = screen.title.resolve(),
                modifier = modifier,
                message = screen.body?.resolve(),
                primary = screen.primary?.let { StatusAction(it.title.resolve(), action(it)) },
                secondary = screen.secondary?.let { StatusAction(it.title.resolve(), action(it)) },
            )
        }

        // CANCELLED was reported and the host removes the screen.
        AntiCheatScreen.Blank -> Box(modifier.fillMaxSize())
    }
}
