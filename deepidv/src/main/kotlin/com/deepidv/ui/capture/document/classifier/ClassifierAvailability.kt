package com.deepidv.ui.capture.document.classifier

import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.workflow.steps.ClassifierFieldsPolicy

/**
 * Whether the classifier works for this session: unknown until its first
 * answer, then available or not for the rest of the session.
 *
 * Shared by every capture of a workflow session. The ID step sends the
 * classifier's fields only once a call has succeeded, because a server that
 * answers the classifier route also accepts its fields. Confined to the capture
 * model's scope, like the scanner.
 */
internal class ClassifierAvailability(
    /** Whether extra frames of each card front go with the submission. */
    override val sendsExtraFrames: Boolean = false,
) : ClassifierFieldsPolicy {

    enum class State { UNKNOWN, AVAILABLE, UNAVAILABLE }

    var state: State = State.UNKNOWN
        private set

    override val sendsClassifierFields: Boolean get() = state == State.AVAILABLE

    /** Records how a call ended. Unavailable is final for the session; any answer makes it available. */
    fun record(response: DetectResponse) {
        if (state == State.UNAVAILABLE) return
        when (response) {
            is DetectResponse.Answer -> state = State.AVAILABLE
            is DetectResponse.Failure ->
                if (response.failure.reason == DetectFailure.Reason.Unavailable) state = State.UNAVAILABLE
        }
    }
}
