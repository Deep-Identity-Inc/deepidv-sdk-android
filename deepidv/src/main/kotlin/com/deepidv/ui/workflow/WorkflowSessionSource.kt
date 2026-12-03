package com.deepidv.ui.workflow

import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowUser

/**
 * Where a workflow run comes from. [Create] opens a session; [Existing] runs one
 * your backend created that has not started; [Resume] continues any session
 * that isn't finished, started or not, from its current step.
 *
 * ```kotlin
 * DeepIDVWorkflowScreen(
 *     client = client,
 *     source = WorkflowSessionSource.Resume(sessionId = savedSessionId),
 * ) { result ->
 *     result.onSuccess { run -> /* run.sessionId, run.sessionStatus */ }
 *         .onFailure { error -> /* DeepIDVException */ }
 * }
 * ```
 */
sealed interface WorkflowSessionSource {

    /**
     * Opens a new session for [workflowId] and runs it.
     *
     * @param workflowId the workflow to run.
     * @param user the person being verified.
     * @param expiresInHours how long the session stays open; `null` keeps the
     *   server's default.
     */
    data class Create(
        val workflowId: String,
        val user: WorkflowUser,
        val expiresInHours: Int? = null,
    ) : WorkflowSessionSource

    /**
     * Runs a session your backend created and that has not started yet. The
     * person's details were supplied when it was created, so none are needed
     * here. A session already started, or finished, fails with
     * `DeepIDVException.Kind.CONFLICT`.
     *
     * @param sessionId the session to run.
     */
    data class Existing(val sessionId: String) : WorkflowSessionSource

    /**
     * Continues a session that isn't finished, whether or not it was started,
     * from its current step. A finished session shows the entry error screen
     * and reports `DeepIDVException.Kind.CONFLICT` with
     * `ApiErrorCode.SESSION_TERMINAL` when that screen is closed or backed out
     * of.
     *
     * @param sessionId the session to continue.
     */
    data class Resume(val sessionId: String) : WorkflowSessionSource
}

/**
 * The run's first call for this source: [create] for [WorkflowSessionSource.Create],
 * [start] for [WorkflowSessionSource.Existing], [resume] for
 * [WorkflowSessionSource.Resume]. Nothing is called until the returned function runs.
 */
internal fun WorkflowSessionSource.entry(
    create: suspend (workflowId: String, user: WorkflowUser, expiresInHours: Int?) -> WorkflowSession,
    start: suspend (String) -> WorkflowExecutionState,
    resume: suspend (String) -> WorkflowExecutionState,
): suspend () -> WorkflowFlowModel.Entry = when (this) {
    is WorkflowSessionSource.Create -> {
        { WorkflowFlowModel.Entry.Created(create(workflowId, user, expiresInHours)) }
    }
    is WorkflowSessionSource.Existing -> {
        { WorkflowFlowModel.Entry.Started(start(sessionId)) }
    }
    is WorkflowSessionSource.Resume -> {
        { WorkflowFlowModel.Entry.Resumed(resume(sessionId)) }
    }
}
