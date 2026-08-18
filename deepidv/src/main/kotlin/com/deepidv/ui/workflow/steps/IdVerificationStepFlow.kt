@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.deepidv.FileInput
import com.deepidv.InternalDeepIDVApi
import com.deepidv.StepRequirements
import com.deepidv.ui.document.DocumentCaptureFlow
import com.deepidv.ui.document.DocumentTypePicker
import com.deepidv.ui.selfie.SelfieCaptureScreen
import com.deepidv.ui.workflow.WorkflowLoading
import com.deepidv.ui.workflow.WorkflowStepContext
import com.deepidv.ui.workflow.WorkflowStepRetry

/**
 * The ID-verification step on screen: a document picker and a camera per slot
 * the workflow asks for, one selfie, then the upload and the submission.
 *
 * Every surface here is the same one the guided flow uses. What is new is the
 * sequencing — which documents, how many sides of each, and what the server
 * makes of them — and that lives in the model rather than in this file.
 */
@Composable
internal fun IdVerificationStepFlow(
    context: WorkflowStepContext,
    requirements: StepRequirements.IdVerification,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val latestContext by rememberUpdatedState(context)

    val model = remember {
        IdVerificationStepModel(
            scope = scope,
            requirements = requirements,
            initialAttemptsRemaining = context.attemptsRemaining,
            upload = { files ->
                latestContext.client.uploadSessionFiles(latestContext.sessionId, files)
            },
            submit = { submission ->
                latestContext.client.submitIdVerificationStep(latestContext.sessionId, submission)
            },
            onCompleted = { outcome -> latestContext.onStepCompleted(outcome) },
            onFailed = { error -> latestContext.onStepFailed(error) },
        )
    }

    LaunchedEffect(model) {
        latestContext.registerCancellation { model.cancel() }
        model.start()
    }

    val phase by model.phase.collectAsState()

    // Back is the step's own for as long as the step is on screen — the outer
    // screen leaves it alone during a step. The capture surfaces already report
    // a cancellation through their own result, so this covers everything else:
    // the picker, the loading states and the retry screen. Without it, back in
    // the middle of a submission would reach the host and the run would end
    // with no result at all.
    BackHandler(enabled = phase.ownsBack) { model.cancel() }

    when (val current = phase) {
        IdVerificationStepModel.Phase.Preparing ->
            WorkflowLoading(message = "Preparing your documents…", modifier = modifier)

        is IdVerificationStepModel.Phase.SelectingType ->
            DocumentTypePicker(
                availableTypes = model.documentTypeOptions.map { it.documentType },
                heading = "Select your ${current.slot.label} ID",
                onSelect = model::selectType,
                modifier = modifier,
                onCancel = model::cancel,
            )

        is IdVerificationStepModel.Phase.CapturingDocument ->
            // Capture only: the images are carried forward as they are, and the
            // step submission is what the server reads them from.
            DocumentCaptureFlow<Pair<FileInput, FileInput?>>(
                documentType = current.documentType,
                complete = { front, back, _ -> front to back },
                onResult = { result ->
                    result.fold(
                        onSuccess = { (front, back) -> model.documentCaptured(front, back) },
                        onFailure = model::documentFailed,
                    )
                },
                modifier = modifier,
                // Taken from the workflow's own front-only list rather than from
                // the document type's default, because the two need not agree and
                // the workflow is the one the submission is judged against.
                captureMode = current.captureMode,
            )

        IdVerificationStepModel.Phase.CapturingSelfie ->
            SelfieCaptureScreen(
                onResult = { result ->
                    result.fold(
                        onSuccess = model::selfieCaptured,
                        onFailure = model::selfieFailed,
                    )
                },
                modifier = modifier,
            )

        IdVerificationStepModel.Phase.Submitting ->
            WorkflowLoading(message = "Checking your documents…", modifier = modifier)

        is IdVerificationStepModel.Phase.Retry ->
            WorkflowStepRetry(
                title = "We couldn't verify your documents",
                message = current.message,
                attemptsRemaining = current.attemptsRemaining,
                onRetry = model::retry,
                onCancel = model::cancel,
                modifier = modifier,
            )

        // The step has reported. What comes next is the orchestrator's to decide,
        // and it is already deciding it.
        IdVerificationStepModel.Phase.Finished -> Unit
    }
}

/**
 * Whether back belongs to this step's own handler in [this] phase.
 *
 * Not while a capture surface is up: those install a handler of their own and
 * report through their result, and a second one here would fight it for the
 * button. Not once the step has reported either — the orchestrator is moving on.
 */
private val IdVerificationStepModel.Phase.ownsBack: Boolean
    get() = when (this) {
        IdVerificationStepModel.Phase.Preparing,
        is IdVerificationStepModel.Phase.SelectingType,
        IdVerificationStepModel.Phase.Submitting,
        is IdVerificationStepModel.Phase.Retry,
        -> true

        is IdVerificationStepModel.Phase.CapturingDocument,
        IdVerificationStepModel.Phase.CapturingSelfie,
        IdVerificationStepModel.Phase.Finished,
        -> false
    }
