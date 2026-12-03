package com.deepidv.ui.workflow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowUser
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.lifecycle.StepModelStore
import com.deepidv.ui.workflow.steps.DefaultCaptureSurfaces

/**
 * Runs a whole verification workflow as one composable.
 *
 * The workflow decides what happens: the server draws up the plan when the
 * session is opened, and this screen renders whichever step it says is current,
 * captures what that step asks for, submits it, and does the same again with
 * whatever comes back. Reconfigure the workflow and the run changes with it —
 * nothing here needs to know in advance.
 *
 * All it takes is your API key. There is no hosted page to redirect to and no
 * session for your backend to mint first.
 *
 * [onResult] fires exactly once. A run whose attempt budget was spent is a
 * **success** carrying a `FAILED` session status, not a failure — the workflow
 * ran, and that was its outcome. A failure means the run itself did not
 * complete: the person backed out, the network gave up, or the workflow contains
 * a step this SDK cannot run.
 *
 * The verdict is not on the result and is not the device's to compute. The server
 * finalises the session, and whether the person was verified resolves downstream
 * of that.
 *
 * Backing out mid-run reports a cancellation and leaves the session to expire on
 * the server's own schedule; the SDK makes no call to abandon it.
 *
 * The host must declare `android.permission.CAMERA` in its manifest.
 *
 * @param client the configured SDK client.
 * @param workflowId the workflow to run.
 * @param user the person being verified.
 * @param onResult invoked once when the run finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVWorkflowScreen(
    client: DeepIDVClient,
    workflowId: String,
    user: WorkflowUser,
    onResult: (Result<WorkflowRunResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestClient by rememberUpdatedState(client)
    WorkflowFlowScreen(
        client = client,
        entry = {
            WorkflowFlowModel.Entry.Created(
                latestClient.createWorkflowSession(workflowId = workflowId, user = user),
            )
        },
        onResult = onResult,
        modifier = modifier,
    )
}

/**
 * Runs a workflow session your backend already created.
 *
 * Same screen, different way in: the session exists and carries the person's
 * details, so this takes it over and runs it rather than opening one of its own.
 * The session must not have been started yet — one already underway comes back as
 * a `CONFLICT`, which the screen reports rather than offering to retry, since
 * trying again would produce the same answer.
 *
 * @param client the configured SDK client.
 * @param sessionId the session to run.
 * @param onResult invoked once when the run finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVWorkflowScreen(
    client: DeepIDVClient,
    sessionId: String,
    onResult: (Result<WorkflowRunResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestClient by rememberUpdatedState(client)
    WorkflowFlowScreen(
        client = client,
        entry = {
            WorkflowFlowModel.Entry.Started(latestClient.startWorkflowSession(sessionId))
        },
        onResult = onResult,
        modifier = modifier,
    )
}

/**
 * The run itself, once there is a way into it.
 *
 * Both entry points share everything past their first call, which is the point:
 * a session opened here and one handed over both arrive as an envelope, and the
 * envelope is what the run is driven from.
 */
@Composable
private fun WorkflowFlowScreen(
    client: DeepIDVClient,
    entry: suspend () -> WorkflowFlowModel.Entry,
    onResult: (Result<WorkflowRunResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val latestClient by rememberUpdatedState(client)
    val latestEntry by rememberUpdatedState(entry)
    val latestOnResult by rememberUpdatedState(onResult)

    // The model is built once and outlives recomposition, so it must not close
    // over a stale client or callback if the host passes new ones on the way
    // through.
    val model = remember {
        WorkflowFlowModel(
            scope = scope,
            entry = { latestEntry() },
            fetchState = { sessionId -> latestClient.fetchWorkflowState(sessionId) },
            supportsStep = WorkflowStepUiRegistry::supports,
            onResult = { result -> latestOnResult(result) },
        )
    }
    LaunchedEffect(model) { model.start() }

    // Temporary until the screen is hosted for rotation: the store lives as long
    // as this composition does.
    val stepModels = remember { StepModelStore(scope) }

    val phase by model.phase.collectAsState()

    DeepIDVScreenRoot(language = client.config.language) {
        Box(modifier.fillMaxSize()) {
            when (val current = phase) {
                WorkflowFlowModel.Phase.Creating ->
                    WorkflowLoading(message = "Preparing your verification…")

                is WorkflowFlowModel.Phase.Failed -> WorkflowEntryFailure(
                    message = WorkflowCopy.GENERIC_FAILURE,
                    onRetry = if (model.canRetryEntry) model::retryEntry else null,
                    onDismiss = model::dismissFailure,
                )

                is WorkflowFlowModel.Phase.RunningStep -> {
                    val plan = model.currentStepPlan
                    val sessionId = model.sessionId
                    if (plan != null && sessionId != null) {
                        // Keyed on the generation as well as the index, so coming
                        // back to the same step after a resync builds a fresh step
                        // model rather than reusing one holding half an attempt.
                        key(current.index, current.generation) {
                            WorkflowStepUiRegistry.StepFlow(
                                WorkflowStepContext(
                                    sessionId = sessionId,
                                    stepId = plan.stepId,
                                    requirements = plan.requirements,
                                    attemptsRemaining = model.attemptsRemaining,
                                    client = latestClient,
                                    documentCamera = latestClient.config.documentCamera,
                                    showsDocumentCaptureIntro = latestClient.config.showsDocumentCaptureIntro,
                                    stepModel = StepModelSlot(
                                        stepModels,
                                        "$sessionId-${current.index}-${current.generation}",
                                    ),
                                    captureSurfaces = DefaultCaptureSurfaces,
                                    registerCancellation = model::registerActiveStepCancellation,
                                    onStepCompleted = model::stepCompleted,
                                    onStepFailed = model::stepFailed,
                                ),
                            )
                        }
                    }
                }

                WorkflowFlowModel.Phase.Resyncing ->
                    WorkflowLoading(message = "Syncing…")

                WorkflowFlowModel.Phase.Finishing ->
                    WorkflowLoading(message = "Finishing up…")

                // Interim until the step-error screen lands: the entry-error
                // layout, offering another go only when one could help.
                is WorkflowFlowModel.Phase.StepError -> WorkflowEntryFailure(
                    message = WorkflowCopy.GENERIC_FAILURE,
                    onRetry = if (model.canRetryStepError) model::retryAfterStepError else null,
                    onDismiss = model::dismissStepError,
                )

                // Unreachable until the thank-you screen is wired: this screen
                // builds its model without `showsCompletion`.
                is WorkflowFlowModel.Phase.Complete -> Unit

                // The result is out, so back belongs to the host — it is the only
                // party that can move on from here.
                WorkflowFlowModel.Phase.Finished -> Unit
            }

            // During a step, back is the step's own: each step flow handles it in
            // every state it is on screen for, either through the capture surface
            // that is up or with a handler of its own, and reports a cancellation
            // through the step. Taking it here would shut a camera down behind
            // its back.
            BackHandler(
                enabled = phase !is WorkflowFlowModel.Phase.Finished &&
                    phase !is WorkflowFlowModel.Phase.RunningStep,
            ) {
                model.cancel()
            }
        }
    }
}
