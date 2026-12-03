package com.deepidv.ui.workflow.steps

import com.deepidv.R
import com.deepidv.WorkflowStepId
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.WorkflowFailureCopy
import com.deepidv.ui.workflow.english
import com.deepidv.ui.workflow.serverFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IdVerificationStepCopyTest {

    @Test
    fun `the picker names the slot`() {
        assertEquals(UiText.Res(R.string.deepidv_which_id_will_you_use), pickerHeading(DocumentSlot.PRIMARY))

        val secondary = pickerHeading(DocumentSlot.SECONDARY)
        assertEquals(
            UiText.Res(R.string.deepidv_now_choose_your_fmt, listOf(UiText.Res(R.string.deepidv_secondary_id))),
            secondary,
        )
        assertEquals("Now choose your secondary ID", english(secondary))
    }

    @Test
    fun `the retry screen says how many attempts are left`() {
        val failure = serverFailure(isRetryable = true)
        val expected = WorkflowFailureCopy.failure(failure, WorkflowStepId.ID_VERIFICATION)

        val withBudget = idRetryScreenCopy(failure, 1)
        assertEquals(UiText.Plural(R.plurals.deepidv_attempts_left, 1), withBudget.note)
        assertEquals(expected.title, withBudget.title)
        assertEquals(expected.body, withBudget.body)

        val unlimited = idRetryScreenCopy(failure, null)
        assertNull(unlimited.note)
        assertEquals(expected.title, unlimited.title)
        assertEquals(expected.body, unlimited.body)
    }
}
