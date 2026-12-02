package com.deepidv.internal.services.workflow

import com.deepidv.DeepIDVException
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowUser
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.models.EmptyBody
import com.deepidv.internal.models.workflow.CreateSessionRequest
import com.deepidv.internal.models.workflow.WorkflowExecutionStateWire
import com.deepidv.internal.models.workflow.WorkflowSessionWire
import com.deepidv.internal.models.workflow.toCreateRequest
import com.deepidv.internal.models.workflow.toSession
import com.deepidv.internal.models.workflow.toState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * Opens workflow sessions, reads where they are, and submits their steps.
 *
 * HTTP and nothing else — the capture surfaces, the camera and the detector all
 * live a module away, which is what keeps every branch here reachable from a
 * plain JVM test with a stubbed transport.
 *
 * Typed step operations are contributed by the file that defines each step type
 * rather than enumerated here, so this class never grows a case per step.
 *
 * [pollSleeper] is a seam of its own rather than the one [ApiClient] uses for
 * retry: the two count different things, and a test asserting a poll schedule
 * should not have to disentangle it from backoff.
 */
internal class WorkflowService(
    val api: ApiClient,
    val pollSleeper: suspend (Duration) -> Unit = { delay(it) },
    val pollInterval: Duration = 1.5.seconds,
    val pollTimeout: Duration = 20.seconds,
) {

    /** The shared route every typed step submission goes through. */
    val steps: WorkflowStepClient = WorkflowStepClient(api)

    /**
     * Opens a headless session against a workflow.
     *
     * The returned plan is the server's, in the server's order: which steps this
     * workflow runs, what each of them needs, and which one to start on.
     *
     * The user's field formats and [expiresInHours] are the server's to judge, so
     * they are sent as given and a rejection comes back as a validation error.
     */
    suspend fun createSession(
        workflowId: String,
        user: WorkflowUser,
        expiresInHours: Int? = null,
    ): WorkflowSession {
        requireWorkflowId(workflowId)
        return api.post<CreateSessionRequest, WorkflowSessionWire>(
            path = "/v1/workflows/${Auth.encodePathSegment(workflowId)}/sessions",
            body = user.toCreateRequest(expiresInHours),
        ).toSession()
    }

    /**
     * Reads where a run currently stands.
     *
     * Read-only and safe to repeat, which is what makes it both the way back from
     * a conflict and the confirmation read at the end of a run.
     */
    suspend fun fetchState(sessionId: String): WorkflowExecutionState {
        requireSessionId(sessionId)
        return api.get<WorkflowExecutionStateWire>(
            path = "${sessionPath(sessionId)}/workflow",
        ).toState()
    }

    /**
     * Picks a run back up from where it stands.
     *
     * One read, no mutation: the state it returns is the one to continue from,
     * attempt budget included. A session that has already finished is refused
     * with [DeepIDVException.sessionTerminal] rather than handed back, because
     * there is nothing left to run.
     */
    suspend fun resumeRun(sessionId: String): WorkflowExecutionState {
        val state = fetchState(sessionId)
        if (state.isTerminal) throw DeepIDVException.sessionTerminal()
        return state
    }

    /**
     * Takes over a session someone else created, and returns the same state a
     * read would.
     *
     * Validate-only: it mutates nothing, so it is safely repeatable right up
     * until the first submission. The server refuses it with a conflict unless
     * the session is still untouched.
     */
    suspend fun startRun(sessionId: String): WorkflowExecutionState {
        requireSessionId(sessionId)
        return api.post<EmptyBody, WorkflowExecutionStateWire>(
            path = "${sessionPath(sessionId)}/workflow/start",
            body = EmptyBody,
        ).toState()
    }
}

/** The prefix every per-session endpoint hangs off. */
internal fun sessionPath(sessionId: String): String =
    "/v1/sessions/${Auth.encodePathSegment(sessionId)}"

/**
 * Rejects an id that could only ever produce a malformed URL.
 *
 * The only checks made locally. Everything else about a request — field formats,
 * ranges, whether a workflow is even active — is the server's judgement, and
 * duplicating it here would mean two sources of truth that can drift apart.
 */
internal fun requireSessionId(sessionId: String) {
    if (sessionId.isBlank()) {
        throw DeepIDVException.validation("sessionId must not be blank.")
    }
}

internal fun requireWorkflowId(workflowId: String) {
    if (workflowId.isBlank()) {
        throw DeepIDVException.validation("workflowId must not be blank.")
    }
}
