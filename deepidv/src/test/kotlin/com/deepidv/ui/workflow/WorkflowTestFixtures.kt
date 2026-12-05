package com.deepidv.ui.workflow

import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVException
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowDocumentSlot
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepPlan
import com.deepidv.WorkflowStepState
import com.deepidv.WorkflowStepStatus
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** The shapes the workflow screens are driven by, built without a server. */

internal fun idRequirements(
    validIdTypes: List<String> = listOf("passport", "drivers-license", "id-card"),
    frontOnlyDocumentTypes: List<String> = listOf("passport"),
    requireSecondaryId: Boolean = false,
    requireTertiaryId: Boolean = false,
): StepRequirements.IdVerification = StepRequirements.IdVerification(
    document = StepRequirements.IdVerification.Document(
        requireFrontOnly = false,
        frontOnlyDocumentTypes = frontOnlyDocumentTypes,
        requireSecondaryId = requireSecondaryId,
        requireTertiaryId = requireTertiaryId,
        validIdTypes = validIdTypes,
        validStates = emptyList(),
    ),
    face = StepRequirements.IdVerification.Face(faceFrontPhotoOnly = true),
)

internal fun livenessRequirements(): StepRequirements.FaceLiveness =
    StepRequirements.FaceLiveness(challengeType = "FaceMovementAndLightChallenge", confidenceThreshold = 80)

internal fun plan(
    stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION,
    status: WorkflowStepStatus = WorkflowStepStatus.PENDING,
    requirements: StepRequirements = if (stepId == WorkflowStepId.FACE_LIVENESS) {
        livenessRequirements()
    } else {
        idRequirements()
    },
): WorkflowStepPlan = WorkflowStepPlan(stepId = stepId, status = status, requirements = requirements)

internal fun twoStepPlan(): List<WorkflowStepPlan> = listOf(
    plan(WorkflowStepId.ID_VERIFICATION),
    plan(WorkflowStepId.FACE_LIVENESS),
)

internal fun session(
    currentStep: Int? = 0,
    steps: List<WorkflowStepPlan> = twoStepPlan(),
): WorkflowSession = WorkflowSession(
    sessionId = "sess-1",
    expiresAt = "2026-08-19T12:00:00Z",
    steps = steps,
    currentStep = currentStep,
)

internal fun stepState(
    stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION,
    status: WorkflowStepStatus = WorkflowStepStatus.PENDING,
    attempts: Int = 0,
    failure: WorkflowFailure? = null,
): WorkflowStepState = WorkflowStepState(
    stepId = stepId,
    status = status,
    attempts = attempts,
    startedAt = null,
    completedAt = null,
    failure = failure,
    requirements = if (stepId == WorkflowStepId.FACE_LIVENESS) {
        livenessRequirements()
    } else {
        idRequirements()
    },
)

internal fun state(
    currentStep: Int? = 0,
    status: SessionStatus = SessionStatus.STARTED,
    sessionProgress: SessionProgress = SessionProgress.STARTED,
    attemptsRemaining: Int? = 3,
    steps: List<WorkflowStepState> = listOf(
        stepState(WorkflowStepId.ID_VERIFICATION),
        stepState(WorkflowStepId.FACE_LIVENESS),
    ),
    sessionFailure: WorkflowSessionFailure? = null,
): WorkflowExecutionState = WorkflowExecutionState(
    sessionId = "sess-1",
    status = status,
    sessionProgress = sessionProgress,
    steps = steps,
    currentStep = currentStep,
    attemptsRemaining = attemptsRemaining,
    sessionFailure = sessionFailure,
)

internal fun outcome(
    stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION,
    stepStatus: WorkflowStepStatus = WorkflowStepStatus.COMPLETED,
    currentStep: Int? = 1,
    attemptsRemaining: Int? = 3,
    sessionStatus: SessionStatus = SessionStatus.STARTED,
    sessionProgress: SessionProgress = SessionProgress.STARTED,
    failure: WorkflowFailure? = null,
    attempts: Int = 1,
    sessionFailure: WorkflowSessionFailure? = null,
): WorkflowStepOutcome = WorkflowStepOutcome(
    stepId = stepId,
    stepStatus = stepStatus,
    failure = failure,
    currentStep = currentStep,
    attemptsRemaining = attemptsRemaining,
    sessionStatus = sessionStatus,
    sessionProgress = sessionProgress,
    attempts = attempts,
    sessionFailure = sessionFailure,
)

internal fun <Payload> envelope(
    payload: Payload,
    stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION,
    stepStatus: WorkflowStepStatus = WorkflowStepStatus.COMPLETED,
    currentStep: Int? = 1,
    attemptsRemaining: Int? = 3,
    sessionStatus: SessionStatus = SessionStatus.STARTED,
    sessionProgress: SessionProgress = SessionProgress.STARTED,
    failure: WorkflowFailure? = null,
): StepSubmissionResult<Payload> = StepSubmissionResult(
    stepId = stepId,
    stepStatus = stepStatus,
    failure = failure,
    sessionFailure = null,
    currentStep = currentStep,
    attemptsRemaining = attemptsRemaining,
    sessionStatus = sessionStatus,
    sessionProgress = sessionProgress,
    payload = payload,
)

/** A conflict in the shape a step endpoint produces. */
internal fun conflict(currentStep: Int? = 1, stepId: String? = "ID_VERIFICATION"): DeepIDVException =
    DeepIDVException.conflict(
        message = "Unexpected step",
        info = ConflictInfo(currentStep = currentStep, stepId = stepId),
    )

/** Captures what a screen reported, and how often. */
internal class RunRecorder {
    var result: Result<WorkflowRunResult>? = null
        private set
    var count: Int = 0
        private set

    val record: (Result<WorkflowRunResult>) -> Unit = { outcome ->
        result = outcome
        count++
    }

    fun success(): WorkflowRunResult =
        assertNotNull(result, "nothing was reported").getOrThrow()

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

/** Captures what a step reported, and how often. */
internal class StepRecorder {
    var completed: WorkflowStepOutcome? = null
        private set
    var failed: DeepIDVException? = null
        private set
    var count: Int = 0
        private set

    val onCompleted: (WorkflowStepOutcome) -> Unit = { outcome ->
        completed = outcome
        count++
    }

    val onFailed: (DeepIDVException) -> Unit = { error ->
        failed = error
        count++
    }

    fun failure(): DeepIDVException = assertNotNull(failed, "nothing failed")

    fun outcome(): WorkflowStepOutcome = assertNotNull(completed, "nothing completed")
}

/** A step failure as the server would send it, with a server-worded [WorkflowFailure.message]. */
internal fun serverFailure(isRetryable: Boolean): WorkflowFailure = WorkflowFailure(
    code = WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
    category = WorkflowFailure.Category.DOCUMENT,
    userAction = if (isRetryable) {
        WorkflowFailure.UserAction.RETAKE_DOCUMENT
    } else {
        WorkflowFailure.UserAction.NONE
    },
    isRetryable = isRetryable,
    slot = WorkflowDocumentSlot.PRIMARY,
    message = "Text on the ID could not be read",
)
