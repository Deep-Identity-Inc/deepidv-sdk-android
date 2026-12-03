package com.deepidv.ui.workflow

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.kit.ErrorStatusScreen
import com.deepidv.ui.components.kit.PreparingScreen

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

/** The dead end when camera access has been refused for good; [purpose] finishes "to …". */
@Composable
internal fun WorkflowPermissionDenied(
    onOpenSettings: () -> Unit,
    purpose: String,
    modifier: Modifier = Modifier,
) {
    CameraPermissionScreen(onOpenSettings = onOpenSettings, modifier = modifier, purpose = purpose)
}
