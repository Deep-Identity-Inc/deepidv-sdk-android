package com.deepidv.ui.flow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.document.DocumentCaptureFlow
import com.deepidv.ui.document.DocumentTypePicker
import com.deepidv.ui.liveness.FaceLivenessFlowScreen
import com.deepidv.ui.selfie.SelfieCaptureScreen
import com.deepidv.ui.theme.DeepIDVThemeProvider

/**
 * The drop-in guided verification flow: one composable that runs a host through
 * every step and reports the outcome once.
 *
 * Picks a document type, captures the document, takes a selfie, then verifies the
 * two together. The document is not scanned along the way — its images are held
 * and sent with the selfie, so the whole flow costs one verification call rather
 * than an OCR pass followed by a second upload of the same photos.
 *
 * A liveness challenge runs between the selfie and the verification unless it
 * is turned off. A check that decides the face was not live does not end the
 * flow — the person is offered another go, or the choice to carry on with that
 * verdict recorded on the result for the caller to act on.
 *
 * [onResult] fires exactly once: with the verdict, with a failure, or with a
 * cancellation when the person backs out of any step.
 *
 * The host must declare `android.permission.CAMERA` in its manifest.
 *
 * @param client the configured SDK client.
 * @param onResult invoked once when the flow finishes, fails or is cancelled.
 * @param includeLiveness whether to run the liveness check. When `false` the
 *   step is skipped and the result's `liveness` is `null`.
 * @param confidenceThreshold the score, 1–100, the liveness check must reach to
 *   pass. Leave it `null` to use the server's default of 80.
 */
@Composable
fun DeepIDVVerificationFlow(
    client: DeepIDVClient,
    onResult: (Result<DeepIDVVerificationResult>) -> Unit,
    modifier: Modifier = Modifier,
    includeLiveness: Boolean = true,
    confidenceThreshold: Int? = null,
) {
    val scope = rememberCoroutineScope()
    val latestClient by rememberUpdatedState(client)
    val latestOnResult by rememberUpdatedState(onResult)
    val model = remember {
        VerificationFlowModel(
            scope = scope,
            verify = { front, back, selfie, type ->
                latestClient.verifyIdentity(
                    documentFront = front,
                    documentBack = back,
                    selfie = selfie,
                    type = type,
                )
            },
            onResult = { result -> latestOnResult(result) },
            includeLiveness = includeLiveness,
        )
    }
    val step by model.step.collectAsState()
    val finished by model.finished.collectAsState()

    DeepIDVThemeProvider {
        Box(modifier.fillMaxSize()) {
            when (step) {
                VerificationFlowModel.Step.SELECT_TYPE -> {
                    BackHandler(enabled = !finished) { model.cancel() }
                    DocumentTypePicker(
                        availableTypes = DocumentType.pickable,
                        heading = "Select your verification method",
                        onSelect = model::selectType,
                    )
                }

                VerificationFlowModel.Step.CAPTURE_DOCUMENT -> {
                    // Capture only: the images are carried forward as they are,
                    // and the single verification call does the reading.
                    DocumentCaptureFlow<Pair<FileInput, FileInput?>>(
                        documentType = model.documentType,
                        complete = { front, back, _ -> front to back },
                        onResult = { result ->
                            result.fold(
                                onSuccess = { (front, back) -> model.documentCaptured(front, back) },
                                onFailure = model::documentFailed,
                            )
                        },
                    )
                }

                VerificationFlowModel.Step.CAPTURE_SELFIE -> {
                    SelfieCaptureScreen(
                        onResult = { result ->
                            result.fold(
                                onSuccess = model::selfieCaptured,
                                onFailure = model::selfieFailed,
                            )
                        },
                    )
                }

                VerificationFlowModel.Step.LIVENESS -> {
                    // No back handler here: the liveness screen owns back, the
                    // same way the capture screens do, and forwards what it
                    // decides through onResult.
                    FaceLivenessFlowScreen(
                        client = client,
                        confidenceThreshold = confidenceThreshold,
                        // Carrying on from a verdict that went against the
                        // person is their call to make, not ours to refuse.
                        onProceed = { liveness -> model.livenessCompleted(liveness) },
                        onResult = { result ->
                            result.fold(
                                // A verdict that did not pass stays on the step,
                                // where the screen is already offering another
                                // go or the choice to continue.
                                onSuccess = { liveness ->
                                    if (liveness.passed) model.livenessCompleted(liveness)
                                },
                                onFailure = model::livenessFailed,
                            )
                        },
                    )
                }

                VerificationFlowModel.Step.VERIFYING -> {
                    BackHandler(enabled = !finished) { model.cancel() }
                    FlowProgress(message = "Verifying your identity…")
                }
            }
        }
    }
}
