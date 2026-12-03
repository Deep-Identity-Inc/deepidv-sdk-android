package com.deepidv.ui.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVException
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.WorkflowFailureCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class AntiCheatPresentationTest {

    private val duplicate = AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.ManualReview)
    private val unique = AntiCheatResult(AntiCheatResult.Verdict.Unique, AntiCheatResult.Action.Allow)
    private val selfExcluded = AntiCheatResult(AntiCheatResult.Verdict.SelfExclusion, AntiCheatResult.Action.Block)
    private val unavailable = AntiCheatResult(AntiCheatResult.Verdict.Unavailable, AntiCheatResult.Action.Allow)
    private val refused = DeepIDVException.cameraPermissionDenied("Camera permission denied.")
    private val offline = DeepIDVException.network("offline")

    @Test
    fun `each state maps to its iOS screen`() {
        val table: List<Pair<AntiCheatModel.State, AntiCheatScreen>> = listOf(
            AntiCheatModel.State.Idle to AntiCheatScreen.Capture,
            AntiCheatModel.State.Capturing to AntiCheatScreen.Capture,
            AntiCheatModel.State.Checking to AntiCheatScreen.Status(
                badge = StatusBadge.Working(DeepIDVIcons.AccountBox),
                title = UiText.Res(R.string.deepidv_checking_your_photo),
                body = UiText.Res(R.string.deepidv_this_only_takes_a_moment),
            ),
            AntiCheatModel.State.Finished(duplicate) to AntiCheatScreen.Status(
                badge = StatusBadge.Warning,
                title = UiText.Res(R.string.deepidv_this_face_is_already_registered),
            ),
            AntiCheatModel.State.Finished(selfExcluded) to AntiCheatScreen.Status(
                badge = StatusBadge.Warning,
                title = UiText.Res(R.string.deepidv_this_face_is_already_registered),
            ),
            AntiCheatModel.State.Finished(unique) to AntiCheatScreen.Status(
                badge = StatusBadge.Success,
                title = UiText.Res(R.string.deepidv_check_complete),
            ),
            AntiCheatModel.State.Finished(unavailable) to AntiCheatScreen.Status(
                badge = StatusBadge.Success,
                title = UiText.Res(R.string.deepidv_check_complete),
            ),
            AntiCheatModel.State.Failed(refused) to AntiCheatScreen.Status(
                badge = StatusBadge.Camera,
                title = UiText.Res(R.string.deepidv_camera_access_is_off),
                body = WorkflowFailureCopy.error(refused).body,
                primary = AntiCheatAction.OPEN_SETTINGS,
                secondary = AntiCheatAction.TRY_AGAIN,
            ),
            AntiCheatModel.State.Failed(offline) to AntiCheatScreen.Status(
                badge = StatusBadge.Warning,
                title = WorkflowFailureCopy.error(offline).title,
                body = WorkflowFailureCopy.error(offline).body,
                primary = AntiCheatAction.TRY_AGAIN,
            ),
            AntiCheatModel.State.Cancelled to AntiCheatScreen.Blank,
        )
        table.forEach { (state, expected) -> assertEquals(expected, antiCheatScreen(state), "$state") }
    }

    @Test
    fun `a refused camera offers settings before try again`() {
        val screen = assertIs<AntiCheatScreen.Status>(antiCheatScreen(AntiCheatModel.State.Failed(refused)))
        assertEquals(AntiCheatAction.OPEN_SETTINGS, screen.primary)
        assertEquals(AntiCheatAction.TRY_AGAIN, screen.secondary)
        assertEquals(UiText.Res(R.string.deepidv_open_settings), AntiCheatAction.OPEN_SETTINGS.title)
        assertEquals(UiText.Res(R.string.deepidv_try_again), AntiCheatAction.TRY_AGAIN.title)
    }

    @Test
    fun `a selfie failure reaches the model as the capture's own error`() {
        assertSame(refused, selfieFailure(refused))
        val cause = IllegalStateException("boom")
        val mapped = selfieFailure(cause)
        assertEquals(DeepIDVException.Kind.NETWORK, mapped.kind)
        assertSame(cause, mapped.cause)
    }
}
