// TODO(phase 4): replace with the custom liveness step flow (CustomFaceLivenessServicing).

package com.deepidv.ui.workflow.steps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.deepidv.DeepIDVException
import com.deepidv.ui.workflow.WorkflowStepContext

/**
 * Why a face liveness step cannot run yet.
 *
 * The step type is still one the server can plan, so the registry keeps
 * claiming it; what it gets is a clear validation failure rather than a step
 * that is silently skipped.
 */
internal fun faceLivenessNotYetSupported(): DeepIDVException =
    DeepIDVException.validation("Face liveness steps are not yet supported by this version of the Android SDK.")

/**
 * Stands in for the face liveness step until native liveness lands: it ends
 * the step as soon as it is shown.
 *
 * Reported from an effect rather than inline, because composition is not the
 * place to fire a callback that ends the run.
 */
@Composable
internal fun FaceLivenessStepPlaceholder(context: WorkflowStepContext) {
    LaunchedEffect(Unit) {
        context.onStepFailed(faceLivenessNotYetSupported())
    }
}
