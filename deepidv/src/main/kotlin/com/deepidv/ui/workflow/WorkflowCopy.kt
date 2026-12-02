package com.deepidv.ui.workflow

/**
 * The only failure wording this screen shows an applicant.
 *
 * Server and developer strings (`WorkflowFailure.message`, `DeepIDVException.message`)
 * are for logs and never reach the screen; these fixed strings stand in for them.
 */
// TODO(phase 2/3): replace with WorkflowFailureCopy
internal object WorkflowCopy {
    /** Shown when the run itself could not be set up or continued. */
    const val GENERIC_FAILURE = "Something went wrong. Please try again."

    /** Shown when a step attempt did not pass and can be tried again. */
    const val STEP_RETRY = "That didn't go through. You can try again."
}
