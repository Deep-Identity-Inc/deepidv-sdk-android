package com.deepidv.ui.components.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme

// Camera permission (iOS CaptureScreens.Permission).
private val CameraDiscSize = 72.dp
private val CameraIconSize = 30.dp
private val CameraButtonMaxWidth = 320.dp
private const val CAMERA_DISC_OPACITY = 0.12f

/**
 * An error's actions: "Try again" then "Close" when a retry can help, otherwise
 * "Close" alone as the primary action.
 */
internal fun errorActions(
    tryAgain: String,
    close: String,
    onRetry: (() -> Unit)?,
    onClose: () -> Unit,
): Pair<StatusAction, StatusAction?> =
    if (onRetry != null) {
        StatusAction(tryAgain, onRetry) to StatusAction(close, onClose)
    } else {
        StatusAction(close, onClose) to null
    }

/** An error: the warning badge, applicant-facing copy, and [errorActions]. */
@Composable
internal fun ErrorStatusScreen(
    title: String,
    message: String,
    onRetry: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (primary, secondary) = errorActions(
        tryAgain = stringResource(R.string.deepidv_try_again),
        close = stringResource(R.string.deepidv_close),
        onRetry = onRetry,
        onClose = onClose,
    )
    StatusScreen(
        badge = StatusBadge.Warning,
        title = title,
        modifier = modifier,
        message = message,
        primary = primary,
        secondary = secondary,
    )
}

/** A wait: a ring turning round [icon], "This only takes a moment" and the security note. */
@Composable
internal fun PreparingScreen(
    title: String,
    icon: ImageVector,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    StatusScreen(
        badge = StatusBadge.Working(icon),
        title = title,
        modifier = modifier,
        message = stringResource(R.string.deepidv_this_only_takes_a_moment),
        onClose = onClose,
    ) {
        SecureNote(Modifier.padding(top = DeepIDVTheme.spacing.sm))
    }
}

/**
 * Camera access is off. Always dark, like the camera screens it stands in for,
 * so it ignores the host's light or dark palette. [purpose] completes
 * "Allow camera access in Settings to …".
 */
@Composable
internal fun CameraPermissionScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    purpose: String = stringResource(R.string.deepidv_scan_your_id),
) {
    val grey = DeepIDVTheme.colors.grey
    val spacing = DeepIDVTheme.spacing
    val title = stringResource(R.string.deepidv_camera_access_is_off)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(grey.s900)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .semantics { paneTitle = title },
    ) {
        val viewportHeight = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md, Alignment.CenterVertically),
        ) {
            Box(
                Modifier
                    .size(CameraDiscSize)
                    .background(Color.White.opacity(CAMERA_DISC_OPACITY), CircleShape)
                    .a11yHidden(),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    DeepIDVIcons.PhotoCamera,
                    contentDescription = null,
                    modifier = Modifier.size(CameraIconSize),
                    colorFilter = ColorFilter.tint(Color.White),
                )
            }
            BasicText(
                title,
                modifier = Modifier.headingSemantics(),
                style = DeepIDVTheme.typography.heading(24.sp).copy(
                    fontWeight = FontWeight.SemiBold,
                    color = grey.s50,
                    textAlign = TextAlign.Center,
                ),
            )
            BasicText(
                stringResource(R.string.deepidv_allow_camera_access_in_settings_to_fmt, purpose),
                style = DeepIDVTheme.typography.body(16.sp).copy(
                    color = grey.s400,
                    textAlign = TextAlign.Center,
                ),
            )
            PrimaryButton(
                stringResource(R.string.deepidv_open_settings),
                onOpenSettings,
                Modifier
                    .padding(top = spacing.sm)
                    .widthIn(max = CameraButtonMaxWidth)
                    .fillMaxWidth(),
            )
        }
    }
}

/** What a liveness result screen says. */
internal data class LivenessResultCopy(
    val badge: StatusBadge,
    val title: UiText,
    val message: UiText,
    val offersRetry: Boolean,
)

/**
 * The copy for a liveness result. A failure uses the iOS retry copy unless the
 * caller passes its own [retryTitle] / [retryMessage]; a pass ignores both.
 */
internal fun livenessResultCopy(
    passed: Boolean,
    retryTitle: UiText? = null,
    retryMessage: UiText? = null,
): LivenessResultCopy = if (passed) {
    LivenessResultCopy(
        StatusBadge.Success,
        UiText.Res(R.string.deepidv_liveness_confirmed),
        UiText.Res(R.string.deepidv_thanks_thats_everything_we_need),
        offersRetry = false,
    )
} else {
    LivenessResultCopy(
        StatusBadge.Retry,
        retryTitle ?: UiText.Res(R.string.deepidv_we_couldnt_verify_you),
        retryMessage ?: UiText.Res(R.string.deepidv_make_sure_your_face_is_well_lit_and_fills_the_oval_then_try_again),
        offersRetry = true,
    )
}

/** "1 attempt left" / "n attempts left", for a status screen's note. */
internal fun attemptsLeftNote(count: Int): UiText = UiText.Plural(R.plurals.deepidv_attempts_left, count)

/**
 * A liveness check's result. Passed: a success with no actions. Failed:
 * "Try again", plus "Cancel" when [onCancel] is set.
 */
@Composable
internal fun LivenessResultScreen(
    passed: Boolean,
    onRetry: () -> Unit,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
    retryTitle: UiText? = null,
    retryMessage: UiText? = null,
) {
    val copy = livenessResultCopy(passed, retryTitle, retryMessage)
    val tryAgain = stringResource(R.string.deepidv_try_again)
    val cancel = stringResource(R.string.deepidv_cancel)
    StatusScreen(
        badge = copy.badge,
        title = copy.title.resolve(),
        modifier = modifier,
        message = copy.message.resolve(),
        primary = if (copy.offersRetry) StatusAction(tryAgain, onRetry) else null,
        secondary = if (copy.offersRetry) onCancel?.let { StatusAction(cancel, it) } else null,
    )
}
