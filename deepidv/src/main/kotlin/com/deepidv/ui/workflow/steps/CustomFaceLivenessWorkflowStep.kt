@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.deepidv.InternalDeepIDVApi
import com.deepidv.R
import com.deepidv.StepRequirements
import com.deepidv.WorkflowStepId
import com.deepidv.ui.capture.permission.rememberCameraAuthorizer
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen
import com.deepidv.ui.liveness.CameraAuthorizerRelay
import com.deepidv.ui.liveness.CustomFaceLivenessFlow
import com.deepidv.ui.liveness.CustomFaceLivenessModel
import com.deepidv.ui.workflow.WorkflowStepContext
import com.deepidv.ui.workflow.WorkflowStepFlow

/**
 * The workflow `FACE_LIVENESS` step in the step registry, run through the
 * native custom liveness check. Ported from iOS `CustomFaceLivenessStepFlowView`.
 *
 * The capture UI, the permission screen and the per-attempt Try again are the
 * attempt flow's ([CustomFaceLivenessFlow]); this step only reconciles each
 * attempt with the run's state and reports the step's outcome.
 */
internal object CustomFaceLivenessWorkflowStep : WorkflowStepFlow {

    override val stepId: WorkflowStepId = WorkflowStepId.FACE_LIVENESS

    override fun accepts(requirements: StepRequirements): Boolean =
        requirements is StepRequirements.FaceLiveness

    /**
     * Both models are kept in the run's step-model store, so a rotation
     * mid-upload neither creates a second liveness session nor uploads twice.
     * There is no cancel on leaving composition here: the run's own
     * cancel-on-dispose reaches the step through `registerCancellation`, and a
     * rotation never cancels.
     */
    @Composable
    override fun Content(context: WorkflowStepContext, modifier: Modifier) {
        val models = context.stepModel.obtain { scope ->
            // Values, not the context: the models outlive the first context, and
            // every callback here is rotation-stable (see WorkflowStepContext).
            val client = context.client
            val sessionId = context.sessionId
            val authorizer = CameraAuthorizerRelay()
            val step = CustomFaceLivenessStepModel(
                stepId = context.stepId,
                attemptsRemaining = context.attemptsRemaining,
                fetchState = { client.fetchWorkflowState(sessionId) },
                scope = scope,
                onStepCompleted = context.onStepCompleted,
                onStepFailed = context.onStepFailed,
            )
            val attempt = CustomFaceLivenessModel(
                service = client.makeCustomFaceLivenessService(),
                sessionId = sessionId,
                scope = scope,
                authorizer = authorizer,
                onResult = step::attemptFinished,
            )
            CustomFaceLivenessStepModels(step, attempt, authorizer)
        }
        // The models outlive the Activity-scoped permission launcher, so the
        // attempt asks through a relay pointed at this composition's authorizer.
        models.authorizer.target = rememberCameraAuthorizer()

        LaunchedEffect(models) { context.registerCancellation { models.cancel() } }

        val state by models.step.state.collectAsState()
        val retryCopy by models.step.retryCopy.collectAsState()
        val attemptState by models.attempt.state.collectAsState()

        Box(modifier.fillMaxSize()) {
            val syncing = state == CustomFaceLivenessStepModel.State.SYNCING
            CustomFaceLivenessFlow(
                model = models.attempt,
                // Under the syncing overlay the attempt's result screen is
                // hidden from accessibility, so Try again cannot be reached.
                modifier = if (syncing) Modifier.clearAndSetSemantics {} else Modifier,
                retryCopy = retryCopy,
                onCancel = models::cancel,
                // Cancel on an error screen reports that error, as back does.
                onErrorCancel = models::dismissError,
            )

            AnimatedVisibility(
                visible = state == CustomFaceLivenessStepModel.State.SYNCING,
                enter = fadeIn(tween(SYNCING_FADE_MILLIS, easing = EaseInOut)),
                exit = fadeOut(tween(SYNCING_FADE_MILLIS, easing = EaseInOut)),
            ) {
                StatusScreen(
                    badge = StatusBadge.Working(DeepIDVIcons.VerifiedUser),
                    title = stringResource(R.string.deepidv_checking_your_result),
                    message = stringResource(R.string.deepidv_this_only_takes_a_moment),
                )
            }
        }

        // While an attempt is in progress the attempt flow's own handler owns
        // back (it calls models.cancel). Otherwise back is the step's: it cancels
        // while syncing or on the result screen, and on an error screen it
        // reports that error.
        BackHandler(enabled = livenessStepBack(state, attemptState) != LivenessStepBack.NOT_OURS) {
            models.back()
        }
    }

    /** The syncing overlay's fade, as on iOS (`easeInOut(duration: 0.25)`). */
    private const val SYNCING_FADE_MILLIS = 250
}
