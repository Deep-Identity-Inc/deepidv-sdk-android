package com.deepidv.ui.workflow.steps

import com.deepidv.R
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepId
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.WorkflowFailureCopy

/**
 * The picker's heading for [slot]: the first document is asked for plainly,
 * each later one by name ("Now choose your secondary ID").
 */
internal fun pickerHeading(slot: DocumentSlot): UiText = if (slot == DocumentSlot.PRIMARY) {
    UiText.Res(R.string.deepidv_which_id_will_you_use)
} else {
    UiText.Res(R.string.deepidv_now_choose_your_fmt, listOf(UiText.Res(slot.title)))
}

/** What the ID step's retry screen says. */
internal data class RetryScreenCopy(val title: UiText, val body: UiText, val note: UiText?)

/**
 * The retry screen for [failure]: the failure's own copy (never the server's
 * message), and how many attempts are left when the server gave a count.
 */
internal fun idRetryScreenCopy(failure: WorkflowFailure?, attemptsRemaining: Int?): RetryScreenCopy {
    val copy = WorkflowFailureCopy.failure(failure, WorkflowStepId.ID_VERIFICATION)
    return RetryScreenCopy(
        title = copy.title,
        body = copy.body,
        note = attemptsRemaining?.let { UiText.Plural(R.plurals.deepidv_attempts_left, it) },
    )
}
