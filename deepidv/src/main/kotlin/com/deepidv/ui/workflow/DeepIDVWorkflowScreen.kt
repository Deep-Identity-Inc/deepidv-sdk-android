package com.deepidv.ui.workflow

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVException
import com.deepidv.DocumentCamera
import com.deepidv.R
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowUser
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CompletionScreen
import com.deepidv.ui.components.kit.ErrorStatusScreen
import com.deepidv.ui.components.kit.PreparingScreen
import com.deepidv.ui.lifecycle.BindFlowLifecycle
import com.deepidv.ui.lifecycle.ResultSink
import com.deepidv.ui.lifecycle.rememberFlowHost
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.workflow.steps.DefaultCaptureSurfaces

/**
 * Runs a server-defined verification workflow as one composable.
 *
 * The workflow decides what happens: the server draws up the plan, and this
 * screen renders whichever step it says is current, captures what that step
 * asks for, submits it, and does the same again with whatever comes back.
 * Reconfigure the workflow and the run changes with it — nothing here needs to
 * know in advance.
 *
 * ```kotlin
 * DeepIDVWorkflowScreen(
 *     client = client,
 *     source = WorkflowSessionSource.Create(workflowId = "wf_123", user = user),
 * ) { result ->
 *     result.onSuccess { run -> /* run.sessionId, run.sessionStatus */ }
 *         .onFailure { error -> /* DeepIDVException: error.kind */ }
 * }
 * ```
 *
 * [source] says where the run comes from: a session this screen opens
 * ([WorkflowSessionSource.Create]), one your backend created and has not
 * started ([WorkflowSessionSource.Existing] — a session already started or
 * finished fails with `CONFLICT`), or any unfinished one, started or not,
 * continued from its current step ([WorkflowSessionSource.Resume] — a finished
 * session shows the entry error screen and reports `CONFLICT` with
 * `ApiErrorCode.SESSION_TERMINAL` when that screen is closed or backed out of).
 *
 * [onResult] fires exactly once. A run whose attempt budget was spent is a
 * **success** carrying a `FAILED` session status, not a failure — the workflow
 * ran, and that was its outcome. A failure means the run itself did not
 * complete: the person backed out, the network gave up, or the workflow
 * contains a step this SDK cannot run. The verdict is not on the result and is
 * not the device's to compute: the server finalises the session, and whether
 * the person was verified resolves downstream of that.
 *
 * Lifecycle:
 * - The run survives rotation and other configuration changes: the session is
 *   never opened twice, and the step in progress is neither restarted nor
 *   re-submitted.
 * - Leaving the screen mid-run (back, navigating away, removing it from
 *   composition) reports `CANCELLED` once and leaves the session to expire on
 *   the server's own schedule; the SDK makes no call to abandon it. Back does
 *   nothing while photos are being sent.
 * - On an error screen, back does what its Close button does: it reports the
 *   error shown (an entry failure, or the step error), not `CANCELLED`.
 *   Removing the screen while an error shows still reports `CANCELLED`.
 * - A submitted run ends on a short thank-you screen when
 *   `DeepIDVConfig.showsCompletionScreen` is on, and reports the run when that
 *   screen closes. Leaving the thank-you screen also reports the run.
 * - Process death starts over from [source]: a [WorkflowSessionSource.Create]
 *   source would open a new session, so keep the session id your backend saw
 *   and restart with [WorkflowSessionSource.Resume].
 * - The client and source are read once, when the run starts. A different
 *   [source] (or [client]) passed to the same instance is ignored; wrap the
 *   screen in `key(source) { … }` to start a new run. Changing the key removes
 *   the old screen, so a run still in progress reports `CANCELLED` to
 *   [onResult] before the new run starts.
 * - [documentCamera] and [onResult], unlike the client and source, are read
 *   on every composition: the latest values are the ones used.
 *
 * The host must declare `android.permission.CAMERA` in its manifest.
 *
 * @param client the configured SDK client.
 * @param source where the run comes from.
 * @param modifier applied to the screen's root.
 * @param documentCamera the camera for the document photos, over
 *   `DeepIDVConfig.documentCamera`; `null` (the default) keeps the config's.
 *   Selfies and the liveness check always use the front camera.
 * @param onResult invoked once when the run finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVWorkflowScreen(
    client: DeepIDVClient,
    source: WorkflowSessionSource,
    modifier: Modifier = Modifier,
    documentCamera: DocumentCamera? = null,
    onResult: (Result<WorkflowRunResult>) -> Unit,
) {
    WorkflowFlowScreen(client, source, modifier, documentCamera, onResult)
}

/**
 * Opens a session for [workflowId] and runs it — shorthand for
 * [WorkflowSessionSource.Create] with the server's default expiry. Everything
 * else is as for the [WorkflowSessionSource] overload.
 *
 * @param client the configured SDK client.
 * @param workflowId the workflow to run.
 * @param user the person being verified.
 * @param modifier applied to the screen's root.
 * @param documentCamera the camera for the document photos, over
 *   `DeepIDVConfig.documentCamera`; `null` (the default) keeps the config's.
 *   Selfies and the liveness check always use the front camera.
 * @param onResult invoked once when the run finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVWorkflowScreen(
    client: DeepIDVClient,
    workflowId: String,
    user: WorkflowUser,
    modifier: Modifier = Modifier,
    documentCamera: DocumentCamera? = null,
    onResult: (Result<WorkflowRunResult>) -> Unit,
) {
    WorkflowFlowScreen(client, WorkflowSessionSource.Create(workflowId, user), modifier, documentCamera, onResult)
}

/**
 * Runs a session your backend already created and has not started —
 * shorthand for [WorkflowSessionSource.Existing]. The person's details were
 * supplied when the session was created, so none are needed here. A session
 * already started, or finished, comes back as a `CONFLICT`, which the screen
 * reports rather than offering to retry. To continue a started session use
 * [WorkflowSessionSource.Resume]. Everything else is as for the
 * [WorkflowSessionSource] overload.
 *
 * @param client the configured SDK client.
 * @param sessionId the session to run.
 * @param modifier applied to the screen's root.
 * @param documentCamera the camera for the document photos, over
 *   `DeepIDVConfig.documentCamera`; `null` (the default) keeps the config's.
 *   Selfies and the liveness check always use the front camera.
 * @param onResult invoked once when the run finishes, fails or is cancelled.
 */
@Composable
fun DeepIDVWorkflowScreen(
    client: DeepIDVClient,
    sessionId: String,
    modifier: Modifier = Modifier,
    documentCamera: DocumentCamera? = null,
    onResult: (Result<WorkflowRunResult>) -> Unit,
) {
    WorkflowFlowScreen(client, WorkflowSessionSource.Existing(sessionId), modifier, documentCamera, onResult)
}

/** The camera for document photos: the screen's [override], else the [config]'s. */
internal fun resolveDocumentCamera(override: DocumentCamera?, config: DocumentCamera): DocumentCamera =
    override ?: config

/** A wait screen's title and the icon its ring turns round. */
internal data class ProgressSpec(@StringRes val title: Int, val icon: ImageVector)

/** The wait screen for [phase], or `null` when [phase] is not a wait. */
internal fun progressSpec(phase: WorkflowFlowModel.Phase): ProgressSpec? = when (phase) {
    WorkflowFlowModel.Phase.Creating ->
        ProgressSpec(R.string.deepidv_preparing_your_verification, DeepIDVIcons.Security)
    WorkflowFlowModel.Phase.Resyncing ->
        ProgressSpec(R.string.deepidv_picking_up_where_you_left_off, DeepIDVIcons.Sync)
    WorkflowFlowModel.Phase.Finishing ->
        ProgressSpec(R.string.deepidv_finishing_up, DeepIDVIcons.VerifiedUser)
    else -> null
}

/** What system back does on the workflow screen. */
internal enum class WorkflowBack {
    /** Ends the run as a cancellation. */
    CANCEL,

    /** Reports the entry error, as the entry error screen's Close does. */
    DISMISS_FAILURE,

    /** Reports the step error, as the step error screen's Close does. */
    DISMISS_STEP_ERROR,

    /** Closes the thank-you screen and reports the run it holds. */
    DISMISS_COMPLETION,

    /** Not the screen's: a step owns back, or the run is over. */
    NOT_OURS,
}

/** What back does in [phase]. */
internal fun workflowBack(phase: WorkflowFlowModel.Phase): WorkflowBack = when (phase) {
    WorkflowFlowModel.Phase.Creating,
    WorkflowFlowModel.Phase.Resyncing,
    WorkflowFlowModel.Phase.Finishing,
    -> WorkflowBack.CANCEL
    // An error screen's back is its only exit, so it reports what Close would.
    is WorkflowFlowModel.Phase.Failed -> WorkflowBack.DISMISS_FAILURE
    is WorkflowFlowModel.Phase.StepError -> WorkflowBack.DISMISS_STEP_ERROR
    is WorkflowFlowModel.Phase.Complete -> WorkflowBack.DISMISS_COMPLETION
    is WorkflowFlowModel.Phase.RunningStep,
    WorkflowFlowModel.Phase.Finished,
    -> WorkflowBack.NOT_OURS
}

/**
 * The key one step instance's model is kept under. The generation is part of
 * it, so coming back to the same step after a resync builds a fresh model
 * rather than reusing one holding half an attempt.
 */
internal fun workflowStepKey(sessionId: String, phase: WorkflowFlowModel.Phase.RunningStep): String =
    "$sessionId-${phase.index}-${phase.generation}"

/**
 * The run itself. The model, the result sink and the step models live in a
 * [rememberFlowHost] host, so a configuration change finds them again; the
 * client and source are captured when the model is first built.
 */
@Composable
private fun WorkflowFlowScreen(
    client: DeepIDVClient,
    source: WorkflowSessionSource,
    modifier: Modifier,
    documentCamera: DocumentCamera?,
    onResult: (Result<WorkflowRunResult>) -> Unit,
) {
    val host = rememberFlowHost()
    // One run per host: a client passed later is ignored, like the source.
    val runClient = host.retain("client") { client }
    val sink = host.retain("result") { ResultSink<WorkflowRunResult>() }
    val model = host.retain("workflow") { scope ->
        WorkflowFlowModel(
            scope = scope,
            entry = source.entry(
                create = runClient::createWorkflowSession,
                start = runClient::startWorkflowSession,
                resume = runClient::resumeWorkflowSession,
            ),
            fetchState = runClient::fetchWorkflowState,
            supportsStep = WorkflowStepUiRegistry::supports,
            showsCompletion = runClient.config.showsCompletionScreen,
            onResult = sink::deliver,
        ).also { host.cancelOnClear = it::cancel }
    }
    LaunchedEffect(model) { model.start() }
    BindFlowLifecycle(sink, host.stepModels, onResult, model::cancel)

    val phase by model.phase.collectAsState()

    DeepIDVScreenRoot(language = runClient.config.language) {
        Box(modifier.fillMaxSize().background(DeepIDVTheme.palette.background)) {
            val current = phase
            val progress = progressSpec(current)
            when {
                progress != null -> PreparingScreen(
                    title = stringResource(progress.title),
                    icon = progress.icon,
                    onClose = model::cancel,
                )

                // Entry and step errors show applicant copy only: the
                // exception's message is a developer string.
                current is WorkflowFlowModel.Phase.Failed -> ErrorStatusScreen(
                    title = stringResource(R.string.deepidv_we_couldnt_start_verification),
                    message = WorkflowFailureCopy.error(current.error).body.resolve(),
                    onRetry = if (model.canRetryEntry) model::retryEntry else null,
                    onClose = model::dismissFailure,
                )

                current is WorkflowFlowModel.Phase.StepError -> {
                    val copy = WorkflowFailureCopy.error(current.error)
                    ErrorStatusScreen(
                        title = copy.title.resolve(),
                        message = copy.body.resolve(),
                        onRetry = if (model.canRetryStepError) model::retryAfterStepError else null,
                        onClose = model::dismissStepError,
                    )
                }

                current is WorkflowFlowModel.Phase.RunningStep -> {
                    val plan = model.currentStepPlan
                    val sessionId = model.sessionId
                    if (plan != null && sessionId != null) {
                        val stepKey = workflowStepKey(sessionId, current)
                        // The new step's model is built during composition below;
                        // this then drops every earlier step's model and its work.
                        LaunchedEffect(stepKey) { host.stepModels.retainOnly(stepKey) }
                        key(stepKey) {
                            WorkflowStepUiRegistry.StepFlow(
                                WorkflowStepContext(
                                    sessionId = sessionId,
                                    stepId = plan.stepId,
                                    requirements = plan.requirements,
                                    attemptsRemaining = model.attemptsRemaining,
                                    client = runClient,
                                    documentCamera = resolveDocumentCamera(
                                        documentCamera,
                                        runClient.config.documentCamera,
                                    ),
                                    showsDocumentCaptureIntro = runClient.config.showsDocumentCaptureIntro,
                                    stepModel = StepModelSlot(host.stepModels, stepKey),
                                    captureSurfaces = DefaultCaptureSurfaces,
                                    registerCancellation = model::registerActiveStepCancellation,
                                    onStepCompleted = model::stepCompleted,
                                    onStepFailed = model::stepFailed,
                                ),
                            )
                        }
                    } else {
                        LaunchedEffect(current) {
                            model.stepFailed(DeepIDVException.validation("Workflow step state is unavailable."))
                        }
                    }
                }

                // The completion screen's own timer is cancelled when it leaves
                // composition, and completionDismissed reports only once.
                current is WorkflowFlowModel.Phase.Complete ->
                    CompletionScreen(onDone = model::completionDismissed)

                current is WorkflowFlowModel.Phase.Finished ->
                    LaunchedEffect(Unit) { host.stepModels.retainOnly(null) }
            }

            // During a step, back is the step's own: each step flow handles it in
            // every state it is on screen for, and reports a cancellation through
            // the step. Once finished, back belongs to the host.
            val back = workflowBack(current)
            BackHandler(enabled = back != WorkflowBack.NOT_OURS) {
                when (back) {
                    WorkflowBack.CANCEL -> model.cancel()
                    WorkflowBack.DISMISS_FAILURE -> model.dismissFailure()
                    WorkflowBack.DISMISS_STEP_ERROR -> model.dismissStepError()
                    WorkflowBack.DISMISS_COMPLETION -> model.completionDismissed()
                    WorkflowBack.NOT_OURS -> Unit
                }
            }
        }
    }
}
