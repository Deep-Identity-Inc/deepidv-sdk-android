@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.deepidv.DocumentCamera
import com.deepidv.InternalDeepIDVApi
import com.deepidv.R
import com.deepidv.StepRequirements
import com.deepidv.WorkflowStepId
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.document.DocumentTypePicker
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.workflow.UnrenderableStep
import com.deepidv.ui.workflow.WorkflowStepContext
import com.deepidv.ui.workflow.WorkflowStepFlow

/** The ID-verification step in the step registry. */
internal object IdVerificationWorkflowStep : WorkflowStepFlow {

    override val stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION

    override fun accepts(requirements: StepRequirements): Boolean =
        requirements is StepRequirements.IdVerification

    @Composable
    override fun Content(context: WorkflowStepContext, modifier: Modifier) {
        val requirements = context.requirements as? StepRequirements.IdVerification
        if (requirements != null) {
            IdVerificationStepFlow(context = context, requirements = requirements, modifier = modifier)
        } else {
            UnrenderableStep(context)
        }
    }
}

/**
 * The ID-verification step on screen: a document picker and a camera per slot
 * the workflow asks for, one selfie, then the upload and the submission.
 *
 * The capture screens come from `context.captureSurfaces`. What is here is the
 * sequencing — which documents, how many sides of each, and what the server
 * makes of them — and that lives in the model rather than in this file.
 *
 * The model is kept in the run's step-model store, so a rotation mid-upload
 * neither restarts the step nor submits it again. There is no cancel on leaving
 * composition here: the run's own cancel-on-dispose reaches the step through
 * `registerCancellation`.
 */
@Composable
internal fun IdVerificationStepFlow(
    context: WorkflowStepContext,
    requirements: StepRequirements.IdVerification,
    modifier: Modifier = Modifier,
) {
    // Built once per step instance from the first context; everything it closes
    // over is rotation-stable (see WorkflowStepContext). The classifier is built
    // with the model and kept with it, so its availability (what the session's
    // classifier has said so far) survives a rotation too.
    val (model, classifier) = context.stepModel.obtain { scope ->
        val classifier = idStepClassifier(context.client, context.sessionId)
        IdStepModels(
            model = IdVerificationStepModel(
                scope = scope,
                requirements = requirements,
                upload = { files -> context.client.uploadSessionFiles(context.sessionId, files) },
                uploadExtraFrames = { files -> context.client.uploadExtraFrames(context.sessionId, files) },
                submit = { submission -> context.client.submitIdVerificationStep(context.sessionId, submission) },
                classifierFields = classifier?.availability,
                onCompleted = context.onStepCompleted,
                onFailed = context.onStepFailed,
            ),
            classifier = classifier,
        )
    }

    LaunchedEffect(model) {
        context.registerCancellation(model::cancel)
        model.start()
    }

    val phase by model.phase.collectAsState()

    // Back is the step's own for as long as the step is on screen — the outer
    // screen leaves it alone during a step. The capture surfaces already report
    // a cancellation through their own result, so this covers everything else:
    // the picker, the blank pre-start screen and the retry screen cancel; while
    // submitting, back is consumed and does nothing, so it never reaches the host.
    BackHandler(enabled = phase.back() != StepBack.NOT_OURS) {
        if (phase.back() == StepBack.CANCEL) model.cancel()
    }

    when (val current = phase) {
        // iOS shows no screen of its own before the first picker: only the background.
        IdVerificationStepModel.Phase.Preparing ->
            Box(modifier.fillMaxSize().background(DeepIDVTheme.palette.background))

        is IdVerificationStepModel.Phase.SelectingType -> key(current.slot) {
            DocumentTypePicker(
                availableTypes = model.documentTypeOptions.map { it.documentType },
                heading = pickerHeading(current.slot).resolve(),
                onSelect = model::selectType,
                modifier = modifier,
                onCancel = model::cancel,
            )
        }

        is IdVerificationStepModel.Phase.CapturingDocument -> key(current.slot, current.documentType) {
            context.captureSurfaces.Document(
                request = idDocumentCaptureRequest(
                    phase = current,
                    camera = context.documentCamera,
                    showsIntro = context.showsDocumentCaptureIntro,
                    classifier = classifier,
                ),
                onFrontCaptured = { report -> model.frontCaptured(report, current.slot) },
                onResult = { result ->
                    result.fold(
                        onSuccess = { captured -> model.documentCaptured(captured.front, captured.back) },
                        onFailure = model::documentFailed,
                    )
                },
                modifier = modifier,
            )
        }

        IdVerificationStepModel.Phase.CapturingSelfie ->
            context.captureSurfaces.Selfie(
                faceFrontPhotoOnly = model.faceFrontPhotoOnly,
                onResult = { result ->
                    result.fold(
                        onSuccess = model::selfieCaptured,
                        onFailure = model::selfieFailed,
                    )
                },
                modifier = modifier,
            )

        IdVerificationStepModel.Phase.Submitting ->
            SubmittingStep(photos = model.submittedPhotos, modifier = modifier)

        is IdVerificationStepModel.Phase.Retry -> {
            val copy = idRetryScreenCopy(current.failure, current.attemptsRemaining)
            StatusScreen(
                badge = StatusBadge.Retry,
                title = copy.title.resolve(),
                modifier = modifier,
                message = copy.body.resolve(),
                note = copy.note?.resolve(),
                primary = StatusAction(stringResource(R.string.deepidv_try_again), model::retry),
                secondary = StatusAction(stringResource(R.string.deepidv_cancel), model::cancel),
            )
        }

        // The step has reported. What comes next is the orchestrator's to decide,
        // and it is already deciding it.
        IdVerificationStepModel.Phase.Finished -> Unit
    }
}

/** What the ID step keeps in the run's step-model store: its model and the session's classifier. */
internal data class IdStepModels(val model: IdVerificationStepModel, val classifier: IdStepClassifier?)

/**
 * The capture request for [phase]: its document and sides, the camera, the
 * intro switch, and the step's [classifier] (`null` for none) with its rules.
 *
 * The sides are taken from the workflow's own front-only list rather than from
 * the document type's default, because the two need not agree and the workflow
 * is the one the submission is judged against.
 *
 * Built afresh on every composition and never used as a `remember` key: it
 * holds a lambda, so two requests for the same capture are never equal.
 */
internal fun idDocumentCaptureRequest(
    phase: IdVerificationStepModel.Phase.CapturingDocument,
    camera: DocumentCamera,
    showsIntro: Boolean,
    classifier: IdStepClassifier?,
): DocumentCaptureRequest {
    val type = phase.documentType
    return DocumentCaptureRequest(
        documentType = type,
        captureMode = phase.captureMode,
        camera = camera,
        showsIntro = showsIntro,
        classifier = classifier?.let { step -> { scope -> step.classifierFor(type, scope) } },
        usesClassifierRules = classifier?.usesClassifierRules == true,
    )
}
