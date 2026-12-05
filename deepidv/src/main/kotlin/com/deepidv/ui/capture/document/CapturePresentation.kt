package com.deepidv.ui.capture.document

import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.components.DeepIDVHaptic
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.document.DocumentNames
import com.deepidv.ui.localization.UiText

/*
 * How the document capture screen presents a stage: which screen, which colour,
 * what sits on the window's edge, the progress bar and the haptic. Pure, so the
 * composables stay thin. iOS `CaptureOverlayView`.
 */

/** The screen shown for a stage. */
internal enum class CaptureScreen { CAMERA, FLIP, DONE, DONE_ANALYZING, PERMISSION }

/**
 * The screen for [stage]: a refused camera wins; the flip and the processing
 * stages have screens of their own, as does the last side's capture. A front
 * captured with a back still to come stays on the camera, frozen in the window.
 */
internal fun captureScreen(stage: CaptureStage, isFinalSide: Boolean, permissionDenied: Boolean): CaptureScreen =
    when {
        permissionDenied -> CaptureScreen.PERMISSION
        stage == CaptureStage.Flip -> CaptureScreen.FLIP
        stage == CaptureStage.Processing -> CaptureScreen.DONE_ANALYZING
        stage == CaptureStage.Captured && isFinalSide -> CaptureScreen.DONE
        else -> CaptureScreen.CAMERA
    }

/**
 * What the flow's one polite live region carries on [screen]: the stage's
 * [copy], spoken as it changes on the camera and as the flip and done screens
 * come in (iOS announces every stage). Nothing on the camera-off screen, whose
 * own heading says what is wrong; the stage's words would not apply there.
 */
internal fun captureAnnouncement(screen: CaptureScreen, copy: CaptureCopy): CaptureCopy? =
    if (screen == CaptureScreen.PERMISSION) null else copy

/** The window's colour for the stage. */
internal fun CaptureStage.tone(): ProgressTone = when (this) {
    CaptureStage.FindDocument -> ProgressTone.IDLE
    is CaptureStage.Adjust, CaptureStage.Checking -> ProgressTone.ACTIVE
    CaptureStage.TurnOver, is CaptureStage.WrongDocument -> ProgressTone.WARNING
    CaptureStage.HealthCard -> ProgressTone.ERROR
    CaptureStage.HoldStill, CaptureStage.Captured, CaptureStage.Flip, CaptureStage.Processing -> ProgressTone.SUCCESS
}

/** The label on the window's top edge. */
internal sealed interface CapturePill {
    /** The document the classifier recognised: [confirmed], or a first guess still being checked. */
    data class Document(val label: UiText, val confirmed: Boolean) : CapturePill

    /** Another kind of document than the one picked. */
    data class Warning(val label: UiText) : CapturePill

    /** A document that can't be used. */
    data class Error(val label: UiText) : CapturePill
}

/**
 * The pill for [stage]: what is wrong with the document, else the document the
 * classifier names ([shown]). A class the SDK has no name for shows nothing.
 * None once a side is captured.
 */
internal fun capturePill(stage: CaptureStage, shown: ShownDocument?): CapturePill? = when (stage) {
    is CaptureStage.WrongDocument -> CapturePill.Warning(DocumentNames.title(stage.kind))
    CaptureStage.HealthCard -> CapturePill.Error(UiText.Res(R.string.deepidv_health_card))
    CaptureStage.FindDocument,
    is CaptureStage.Adjust,
    CaptureStage.Checking,
    CaptureStage.TurnOver,
    CaptureStage.HoldStill,
    -> shown?.let { document ->
        DocumentNames.label(document.id)?.let { CapturePill.Document(it, document.confirmed) }
    }
    CaptureStage.Captured, CaptureStage.Flip, CaptureStage.Processing -> null
}

/** The progress bar at the top. */
internal sealed interface CaptureProgress {
    /** Moving back and forth: the document is being checked. */
    data object Sweep : CaptureProgress

    /** Filling to [fraction] (0–1): the photo is about to be taken. */
    data class Fill(val fraction: Float) : CaptureProgress
}

/** The progress bar for [stage]: a sweep while checking, the hold while holding still, else none. */
internal fun captureProgress(stage: CaptureStage, holdProgress: Float): CaptureProgress? = when (stage) {
    CaptureStage.Checking -> CaptureProgress.Sweep
    CaptureStage.HoldStill -> CaptureProgress.Fill(holdProgress)
    else -> null
}

/** The haptic when the screen moves to [stage]: success on a capture, a warning on a problem. */
internal fun stageHaptic(stage: CaptureStage): DeepIDVHaptic? = when {
    stage == CaptureStage.Captured -> DeepIDVHaptic.SUCCESS
    stage.isProblem -> DeepIDVHaptic.WARNING
    else -> null
}

/** Whether the window breathes: only while waiting for a document, and never under reduce motion. */
internal fun windowPulses(stage: CaptureStage, reduceMotion: Boolean): Boolean =
    stage == CaptureStage.FindDocument && !reduceMotion
