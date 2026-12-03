package com.deepidv.ui.workflow

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.kit.ErrorStatusScreen
import com.deepidv.ui.components.kit.PreparingScreen
import com.deepidv.ui.components.kit.StatusAction
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.components.kit.StatusScreen


/**
 * Everything the workflow runner draws that is not a capture surface.
 *
 * The steps bring their own screens — the camera, the picker, the detector — so
 * what is left is the space between them: the wait while the server is asked
 * where the run is, and the two places a person is offered a decision.
 */

/** The wait while a session is opened, re-read, or confirmed. */
@Composable
internal fun WorkflowLoading(message: String, modifier: Modifier = Modifier) {
    PreparingScreen(title = message, icon = DeepIDVIcons.Sync, onClose = null, modifier = modifier)
}

/**
 * A run that never got going.
 *
 * [onRetry] is absent when going again could not possibly help — a session that
 * has already been started cannot be started twice, and offering to try talks
 * past what the server actually said. Closing always works, and it is what
 * hands the failure back to the host.
 */
@Composable
internal fun WorkflowEntryFailure(
    message: String,
    onRetry: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ErrorStatusScreen(
        title = stringResource(R.string.deepidv_we_couldnt_start_verification),
        message = message,
        onRetry = onRetry,
        onClose = onDismiss,
        modifier = modifier,
    )
}

/**
 * An attempt that did not land, on a step that has budget for another.
 *
 * [attemptsRemaining] is the server's count and is shown as given, never
 * computed: the run's budget is not the device's to reason about, and a number
 * derived here could disagree with the one the next submission is judged against.
 */
@Composable
internal fun WorkflowStepRetry(
    title: String,
    message: String,
    attemptsRemaining: Int?,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StatusScreen(
        badge = StatusBadge.Retry,
        title = title,
        modifier = modifier,
        message = message,
        note = attemptsRemaining?.let { pluralStringResource(R.plurals.deepidv_attempts_left, it, it) },
        primary = StatusAction(stringResource(R.string.deepidv_try_again), onRetry),
        secondary = StatusAction(stringResource(R.string.deepidv_cancel), onCancel),
    )
}

/** The dead end when camera access has been refused for good; [purpose] finishes "to …". */
@Composable
internal fun WorkflowPermissionDenied(
    onOpenSettings: () -> Unit,
    purpose: String,
    modifier: Modifier = Modifier,
) {
    CameraPermissionScreen(onOpenSettings = onOpenSettings, modifier = modifier, purpose = purpose)
}
