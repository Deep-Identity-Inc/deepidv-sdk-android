package com.deepidv.ui.capture.selfie

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.deepidv.R
import com.deepidv.ui.capture.face.FaceCaptureOverlay
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.capture.layout.CaptureRoundButton
import com.deepidv.ui.components.AnnouncementRegion
import com.deepidv.ui.components.DeepIDVHaptic
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CameraPermissionScreen
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.components.rememberAnnouncementState
import com.deepidv.ui.components.rememberHaptics
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.localization.resolve

/**
 * The words above the oval (iOS `SelfieCaptureOverlayView.copy`): what to fix,
 * or, once the photo is taken, that it was. [instruction] is the subtitle while
 * no face is found.
 */
internal fun selfieCopy(guidance: SelfieGuidance?, captured: Boolean, instruction: UiText): CaptureCopy {
    if (captured) return copy(R.string.deepidv_got_it, R.string.deepidv_your_selfie_was_taken)
    return when (guidance) {
        null, SelfieGuidance.NO_FACE ->
            CaptureCopy(UiText.Res(R.string.deepidv_position_your_face_in_the_oval), instruction)
        SelfieGuidance.MULTIPLE_FACES ->
            copy(R.string.deepidv_only_your_face_please, R.string.deepidv_make_sure_no_one_else_is_in_view)
        SelfieGuidance.MOVE_CLOSER ->
            copy(R.string.deepidv_move_a_little_closer, R.string.deepidv_your_face_should_fill_the_oval)
        SelfieGuidance.CENTER_FACE ->
            copy(R.string.deepidv_center_your_face_in_the_oval, R.string.deepidv_look_straight_at_the_screen)
        SelfieGuidance.HOLD_STEADY ->
            copy(R.string.deepidv_hold_still_ellipsis, R.string.deepidv_taking_the_photo)
    }
}

private fun copy(title: Int, subtitle: Int) = CaptureCopy(UiText.Res(title), UiText.Res(subtitle))

/**
 * The oval's colour (iOS `SelfieCaptureOverlayView.tone`): white while looking,
 * blue while lining up, amber for someone else in view, green when the photo is
 * about to be taken or was.
 */
internal fun selfieTone(guidance: SelfieGuidance?, captured: Boolean): ProgressTone {
    if (captured) return ProgressTone.SUCCESS
    return when (guidance) {
        null, SelfieGuidance.NO_FACE -> ProgressTone.IDLE
        SelfieGuidance.MOVE_CLOSER, SelfieGuidance.CENTER_FACE -> ProgressTone.ACTIVE
        SelfieGuidance.MULTIPLE_FACES -> ProgressTone.WARNING
        SelfieGuidance.HOLD_STEADY -> ProgressTone.SUCCESS
    }
}

/**
 * Everything drawn over the selfie camera, ported from iOS
 * `SelfieCaptureOverlayView`: the face oval with words and a colour that follow
 * the framing, the photo frozen with a tick once taken, the manual shutter and
 * the close button. Camera access off gets its own screen.
 *
 * Each new hint is spoken; the success haptic fires once, when the photo is taken.
 * The close button is withdrawn once the result is out: there is nothing left to
 * cancel, and the host owns what happens next.
 */
@Composable
internal fun SelfieCaptureOverlay(
    instruction: UiText,
    state: SelfieCaptureModel.State,
    onManualCapture: () -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.permissionDenied) {
        Box(modifier.fillMaxSize()) {
            CameraPermissionScreen(
                onOpenSettings = onOpenSettings,
                purpose = stringResource(R.string.deepidv_take_a_selfie),
            )
            CaptureRoundButton(
                icon = DeepIDVIcons.Close,
                label = stringResource(R.string.deepidv_cancel),
                onClick = onCancel,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
        return
    }

    val resources = LocalResources.current
    val announcements = rememberAnnouncementState()
    LaunchedEffect(state.guidance) {
        val guidance = state.guidance ?: return@LaunchedEffect
        // The hint's title, as iOS `hintText`; it never depends on the instruction.
        announcements.announce(selfieCopy(guidance, captured = false, instruction).title.resolve(resources))
    }

    val haptics = rememberHaptics()
    LaunchedEffect(state.captured) {
        if (state.captured) haptics(DeepIDVHaptic.SUCCESS)
    }

    val words = selfieCopy(state.guidance, state.captured, instruction)
    Box(modifier.fillMaxSize()) {
        FaceCaptureOverlay(
            title = words.title,
            subtitle = words.subtitle,
            tone = selfieTone(state.guidance, state.captured),
            capturedImage = state.capturedImage,
            manualShutterVisible = state.manualShutterVisible && !state.captured,
            onManualCapture = onManualCapture,
            onCancel = onCancel.takeUnless { state.finished },
        )
        AnnouncementRegion(announcements)
    }
}
