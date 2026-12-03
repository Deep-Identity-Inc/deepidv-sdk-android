package com.deepidv.ui.flow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.document.DocumentTypePicker
import com.deepidv.ui.lifecycle.BindFlowLifecycle
import com.deepidv.ui.lifecycle.ResultSink
import com.deepidv.ui.lifecycle.rememberFlowHost
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.workflow.resolveDocumentCamera
import com.deepidv.ui.workflow.steps.DefaultCaptureSurfaces
import com.deepidv.ui.workflow.steps.DocumentCaptureRequest

/**
 * The drop-in guided verification flow: one composable that runs the whole
 * identity check — pick a document type, photograph the front (and back),
 * take a selfie, then verify the document and face together server-side — and
 * reports the aggregate [DeepIDVVerificationResult] once.
 *
 * ```kotlin
 * DeepIDVVerificationFlow(client = client) { result ->
 *     result.onSuccess { outcome ->
 *         outcome.identity.verified   // the document and face verdict
 *         outcome.antiCheat           // set when igamingSessionId was given
 *     }.onFailure { error -> /* DeepIDVException: error.kind */ }
 * }
 * ```
 *
 * The document is not scanned along the way: its images are held and sent with
 * the selfie, so the flow costs one verification call rather than an OCR pass
 * followed by a second upload of the same photos.
 *
 * Face liveness is not part of this flow: it runs against a workflow session,
 * so hosts that need it use `DeepIDVWorkflowScreen`, which runs the
 * `ID_VERIFICATION` and `FACE_LIVENESS` steps in order.
 *
 * With [igamingSessionId] given, an anti-cheat check (face dedup and
 * self-exclusion) runs between the selfie and the verification, **on the selfie
 * already captured** — no second capture. A `block` action ends the flow as
 * `DeepIDVException.Kind.ANTI_CHEAT_BLOCKED`; every other verdict rides
 * [DeepIDVVerificationResult.antiCheat] for the host to act on. A session whose
 * workflow has no anti-cheat step ends the flow as `CONFLICT` with
 * `ApiErrorCode.STEP_NOT_CONFIGURED`; the check is never silently skipped.
 *
 * [onResult] fires exactly once: with the verdict, with a failure, or with a
 * cancellation.
 *
 * Lifecycle:
 * - The flow survives rotation and other configuration changes: the step in
 *   progress carries on, and a check or verification already sent is neither
 *   restarted nor sent again.
 * - Leaving the screen mid-flow (back, navigating away, removing it from
 *   composition) reports `CANCELLED` once and abandons any call in flight.
 * - Process death starts the flow over.
 * - The client and [igamingSessionId] are read once, when the flow starts; wrap
 *   the screen in `key(…) { … }` to start a new one. Changing the key removes
 *   the old screen, so a flow still in progress reports `CANCELLED` to
 *   [onResult] before the new one starts.
 * - [documentCamera] and [onResult], unlike the client and [igamingSessionId],
 *   are read on every composition: the latest values are the ones used.
 *
 * The host must declare `android.permission.CAMERA` in its manifest.
 *
 * @param client the configured SDK client.
 * @param modifier applied to the screen's root.
 * @param igamingSessionId the iGaming session to run the anti-cheat check
 *   against; `null` (the default) runs no check.
 * @param documentCamera the camera for the document photos, over
 *   `DeepIDVConfig.documentCamera`; `null` (the default) keeps the config's.
 *   The selfie always uses the front camera.
 * @param onResult invoked once when the flow finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVVerificationFlow(
    client: DeepIDVClient,
    modifier: Modifier = Modifier,
    igamingSessionId: String? = null,
    documentCamera: DocumentCamera? = null,
    onResult: (Result<DeepIDVVerificationResult>) -> Unit,
) {
    val host = rememberFlowHost()
    // One flow per host: a client or session id passed later is ignored.
    val flowClient = host.retain("client") { client }
    val sink = host.retain("result") { ResultSink<DeepIDVVerificationResult>() }
    val model = host.retain("guided") { scope ->
        VerificationFlowModel(
            scope = scope,
            antiCheat = igamingSessionId?.let { id ->
                { image -> flowClient.checkAntiCheat(id, image) }
            },
            verify = { front, back, selfie, type ->
                flowClient.verifyIdentity(
                    documentFront = front,
                    documentBack = back,
                    selfie = selfie,
                    type = type,
                )
            },
            onResult = sink::deliver,
        ).also { host.cancelOnClear = it::cancel }
    }
    BindFlowLifecycle(sink, host.stepModels, onResult, model::cancel)

    val step by model.step.collectAsState()
    val finished by model.finished.collectAsState()

    DeepIDVScreenRoot(language = flowClient.config.language) {
        Box(modifier.fillMaxSize().background(DeepIDVTheme.palette.background)) {
            when (val current = step) {
                VerificationFlowModel.Step.SELECT_TYPE -> {
                    BackHandler(enabled = !finished) { model.cancel() }
                    DocumentTypePicker(
                        availableTypes = DocumentType.pickable,
                        heading = stringResource(R.string.deepidv_which_id_will_you_use),
                        onSelect = model::selectType,
                    )
                }

                VerificationFlowModel.Step.CAPTURE_DOCUMENT -> {
                    // Capture only: the images are carried forward as they are,
                    // and the single verification call does the reading.
                    DefaultCaptureSurfaces.Document(
                        request = DocumentCaptureRequest(
                            documentType = model.documentType,
                            captureMode = null,
                            camera = resolveDocumentCamera(documentCamera, flowClient.config.documentCamera),
                            showsIntro = flowClient.config.showsDocumentCaptureIntro,
                        ),
                        onFrontCaptured = {},
                        onResult = { result ->
                            result.fold(
                                onSuccess = { model.documentCaptured(it.front, it.back) },
                                onFailure = model::documentFailed,
                            )
                        },
                        modifier = Modifier,
                    )
                }

                VerificationFlowModel.Step.CAPTURE_SELFIE -> {
                    DefaultCaptureSurfaces.Selfie(
                        faceFrontPhotoOnly = false,
                        onResult = { result ->
                            result.fold(
                                onSuccess = model::selfieCaptured,
                                onFailure = model::selfieFailed,
                            )
                        },
                        modifier = Modifier,
                    )
                }

                VerificationFlowModel.Step.ANTI_CHEAT,
                VerificationFlowModel.Step.VERIFYING,
                -> {
                    BackHandler(enabled = !finished) { model.cancel() }
                    StatusScreen(
                        badge = StatusBadge.Working(DeepIDVIcons.VerifiedUser),
                        title = stringResource(guidedProgressTitle(current)!!),
                        message = stringResource(R.string.deepidv_this_only_takes_a_moment),
                    )
                }
            }
        }
    }
}
