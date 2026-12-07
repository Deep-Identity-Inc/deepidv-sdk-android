package com.deepidv.docs

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.deepidv.ChallengeType
import com.deepidv.DeepIDVLanguage
import com.deepidv.DocumentType
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.ui.capture.document.Adjustment
import com.deepidv.ui.capture.document.CaptureStage
import com.deepidv.ui.capture.selfie.SelfieGuidance
import com.deepidv.ui.reverify.ReVerifyPhase
import com.deepidv.ui.theme.DeepIDVAppearance
import com.deepidv.ui.theme.DeepIDVColorScheme
import com.deepidv.ui.theme.ProvideDeepIDVAppearance
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The phone screenshots, as 1600 x 3470 px devices; tools/render-doc-screenshots.sh
 * scales them to the iOS sizes and builds the animations and composites.
 * Names match the iOS images; `name.N` is frame or panel N of `name`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w420dp-h900dp-xxxhdpi")
class PhoneShots : ShotRunner(DeviceSpec.Phone) {

    @Test
    fun documentCapture() = render(
        listOf(
            Shot("document-capture-find", darkScreen = true) {
                DocumentCameraShot(CaptureStage.FindDocument, document = null)
            },
            Shot("document-capture-checking", darkScreen = true) {
                DocumentCameraShot(CaptureStage.Checking, shown = ontarioGuess)
            },
            Shot("document-capture-hold-still", darkScreen = true) {
                DocumentCameraShot(CaptureStage.HoldStill, shown = ontario, holdProgress = 0.55f)
            },
            Shot("document-capture-upside-down", darkScreen = true) {
                DocumentCameraShot(CaptureStage.TurnOver, shown = ontarioGuess, manualShutter = true, upsideDown = true)
            },
            Shot("document-capture-wrong-document", darkScreen = true) {
                DocumentCameraShot(CaptureStage.WrongDocument(DocumentClassKind.PASSPORT))
            },
            Shot("document-capture-health-card", darkScreen = true) {
                DocumentCameraShot(CaptureStage.HealthCard, manualShutter = true)
            },
            Shot("document-capture-captured", darkScreen = true) {
                DocumentCameraShot(CaptureStage.Captured, isFinalSide = false)
            },
            // Mid-turn: the loop holds the front for 0.9 s, then turns to the back.
            Shot("document-capture-flip", darkScreen = true, settleMillis = 1_600) { FlipShot() },
            Shot("document-capture-done", darkScreen = true) { DoneShot() },
            Shot("document-capture-passport", darkScreen = true) {
                DocumentCameraShot(
                    CaptureStage.FindDocument,
                    type = DocumentType.PASSPORT,
                    document = SampleDocument.PASSPORT,
                )
            },
            Shot("document-capture-permission", darkScreen = true) { PermissionShot() },
            Shot("document-capture-picker", darkScreen = false) { PickerShot() },
            Shot("document-capture-tips", darkScreen = true) { TipsShot() },
        ),
    )

    @Test
    fun faceCapture() = render(
        listOf(
            Shot("liveness-position", darkScreen = true) {
                LivenessShot(ChallengeType.FACE_MOVEMENT_AND_LIGHT, centered = false)
            },
            Shot("liveness-ring", darkScreen = true) {
                LivenessShot(ChallengeType.FACE_MOVEMENT, centered = true, progress = 0.66f)
            },
            Shot("liveness-flash", darkScreen = true) {
                LivenessShot(ChallengeType.FACE_MOVEMENT_AND_LIGHT, centered = true, progress = 0.5f, flashColor = "#00FF00")
            },
            Shot("liveness-passed", darkScreen = false) { LivenessResultShot(passed = true) },
            Shot("liveness-retry", darkScreen = false) { LivenessResultShot(passed = false) },
            Shot("selfie-position", darkScreen = true) { SelfieShot(guidance = SelfieGuidance.NO_FACE) },
            Shot("selfie-hold-still", darkScreen = true) {
                SelfieShot(guidance = SelfieGuidance.HOLD_STEADY, manualShutter = true)
            },
            Shot("selfie-taken", darkScreen = true) { SelfieShot(guidance = null, captured = true) },
            Shot("reverify-getting-ready", darkScreen = false) { ReVerifyProgressShot(ReVerifyPhase.Checking) },
            Shot("reverify-checking", darkScreen = false) { ReVerifyProgressShot(ReVerifyPhase.Deciding) },
            Shot("reverify-failed", darkScreen = false) { ReVerifyFailedShot() },
        ),
    )

    @Test
    fun workflow() = render(
        listOf(
            Shot("workflow-preparing-light", darkScreen = false) { PreparingShot() },
            Shot("workflow-retry-light", darkScreen = false) { RetryShot() },
            Shot("workflow-submitting-light", darkScreen = false) { SubmittingShot() },
            Shot("workflow-thank-you-light", darkScreen = false) { ThankYouShot() },
        ),
    )

    /** The frames of document-capture-sequence: find, check, the hold filling, captured. */
    @Test
    fun documentSequence() = render(
        buildList {
            add(Shot("document-capture-sequence.1", darkScreen = true) {
                DocumentCameraShot(CaptureStage.FindDocument, document = null)
            })
            add(Shot("document-capture-sequence.2", darkScreen = true) {
                DocumentCameraShot(CaptureStage.Checking, shown = ontarioGuess)
            })
            listOf(0.05f, 0.2f, 0.4f, 0.6f, 0.8f, 1f).forEachIndexed { i, hold ->
                add(Shot("document-capture-sequence.${i + 3}", darkScreen = true) {
                    DocumentCameraShot(CaptureStage.HoldStill, shown = ontario, holdProgress = hold)
                })
            }
            add(Shot("document-capture-sequence.9", darkScreen = true) {
                DocumentCameraShot(CaptureStage.Captured, isFinalSide = false)
            })
        },
    )

    /** The frames of liveness-ring-sequence: the ring from empty to full in tenths. */
    @Test
    fun livenessSequence() = render(
        (0..10).map { i ->
            Shot("liveness-ring-sequence.${i + 1}", darkScreen = true) {
                LivenessShot(ChallengeType.FACE_MOVEMENT, centered = true, progress = i / 10f)
            }
        },
    )

    /** The four adjustments, for document-capture-adjust. */
    @Test
    fun adjustments() = render(
        listOf(Adjustment.MOVE_CLOSER, Adjustment.FIT_IN_FRAME, Adjustment.REDUCE_GLARE, Adjustment.TURN_TO_LANDSCAPE)
            .mapIndexed { i, adjustment ->
                Shot("document-capture-adjust.${i + 1}", darkScreen = true) {
                    DocumentCameraShot(CaptureStage.Adjust(adjustment))
                }
            },
    )

    /** The same message in English, Spanish and French, for languages-compare. */
    @Test
    fun languages() = render(
        listOf(DeepIDVLanguage.ENGLISH, DeepIDVLanguage.SPANISH, DeepIDVLanguage.FRENCH).mapIndexed { i, language ->
            Shot("languages-compare.${i + 1}", darkScreen = true) {
                DocumentCameraShot(CaptureStage.WrongDocument(DocumentClassKind.PASSPORT), language = language)
            }
        },
    )

    /**
     * branding-compare: the capture screen (top) and the ID retry screen
     * (bottom) in three brands: deepidv's default; an indigo dark brand with a
     * serif face and 8 dp corners; a yellow light brand with teal success,
     * square corners and a condensed bold heading face.
     */
    @Test
    fun branding() = render(
        brands.flatMapIndexed { i, brand ->
            listOf(
                Shot("branding-compare.${i + 1}", darkScreen = true) {
                    Branded(brand) { DocumentCameraShot(CaptureStage.HoldStill, shown = ontario, holdProgress = 0.55f) }
                },
                Shot("branding-compare.${i + 4}", darkScreen = brand.colorScheme == DeepIDVColorScheme.DARK) {
                    Branded(brand) { RetryShot() }
                },
            )
        },
    )

    /** The thank-you screen in light and dark, for appearance-light-dark. */
    @Test
    fun appearance() = render(
        listOf(
            Shot("appearance-light-dark.1", darkScreen = false) { LightAppearance { ThankYouShot() } },
            Shot("appearance-light-dark.2", darkScreen = true) { DarkAppearance { ThankYouShot() } },
        ),
    )

    private companion object {
        val brands = listOf(
            DeepIDVAppearance(colorScheme = DeepIDVColorScheme.LIGHT),
            DeepIDVAppearance(
                accentColor = Color(0xFF4F46E5),
                fontFamily = FontFamily.Serif,
                cornerRadius = 8.dp,
                colorScheme = DeepIDVColorScheme.DARK,
            ),
            DeepIDVAppearance(
                accentColor = Color(0xFFFFD509),
                successColor = Color(0xFF02C1A5),
                headingFontFamily = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD)),
                cornerRadius = 0.dp,
                colorScheme = DeepIDVColorScheme.LIGHT,
            ),
        )
    }
}

@Composable
private fun Branded(appearance: DeepIDVAppearance, content: @Composable () -> Unit) {
    ProvideDeepIDVAppearance(appearance, content)
}
