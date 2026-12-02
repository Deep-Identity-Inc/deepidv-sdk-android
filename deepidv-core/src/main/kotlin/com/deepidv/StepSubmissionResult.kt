package com.deepidv

/**
 * What the server answers with when a step is submitted: where that step landed,
 * and where the run goes next.
 *
 * A submission that was rejected on its merits — a document that did not read, a
 * face that was not live — arrives here as a perfectly ordinary result with a
 * failed [stepStatus] and a [failure], not as an error. Only the run
 * itself breaking down is an exception.
 *
 * [currentStep] is `null` once the run is over, and [attemptsRemaining] is `null`
 * when the budget is unlimited.
 *
 * [payload] is whatever the step type adds on top of the shared fields. The
 * server spreads those keys alongside the rest rather than nesting them, and the
 * decode reflects that.
 *
 * Not part of the supported surface; hidden for parity with iOS 1.3.0.
 */
@InternalDeepIDVApi
data class StepSubmissionResult<Payload>(
    val stepId: WorkflowStepId,
    val stepStatus: WorkflowStepStatus,
    val failure: WorkflowFailure?,
    val sessionFailure: WorkflowSessionFailure?,
    val currentStep: Int?,
    val attemptsRemaining: Int?,
    val sessionStatus: SessionStatus,
    val sessionProgress: SessionProgress,
    val payload: Payload,
)

/**
 * The payload of a step that adds nothing to the shared envelope.
 *
 * Not part of the supported surface; hidden for parity with iOS 1.3.0.
 */
@InternalDeepIDVApi
object EmptyStepPayload
