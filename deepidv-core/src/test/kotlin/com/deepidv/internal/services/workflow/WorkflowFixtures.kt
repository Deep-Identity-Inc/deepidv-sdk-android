package com.deepidv.internal.services.workflow

import com.deepidv.WorkflowUser
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.services.testConfig
import kotlin.time.Duration

/** The bodies the workflow endpoints answer with, shared across the suites. */

internal val idRequirements = """
    {
      "document": {
        "require_front_only": false,
        "front_only_document_types": ["passport"],
        "require_secondary_id": false,
        "require_tertiary_id": false,
        "valid_id_types": ["passport", "drivers-license", "id-card"],
        "valid_states": ["CA", "NY"]
      },
      "face": { "face_front_photo_only": true }
    }
""".trimIndent()

internal val livenessRequirements = """
    {"challenge_type":"FaceMovementAndLightChallenge","confidence_threshold":80}
""".trimIndent()

internal val createSessionBody = """
    {
      "session_id": "sess-1",
      "expires_at": "2026-08-19T12:00:00Z",
      "steps": [
        {"step_id":"ID_VERIFICATION","status":"PENDING","requirements":$idRequirements},
        {"step_id":"FACE_LIVENESS","status":"PENDING","requirements":$livenessRequirements}
      ],
      "current_step": 0
    }
""".trimIndent()

internal val executionStateBody = """
    {
      "session_id": "sess-1",
      "status": "STARTED",
      "session_progress": "STARTED",
      "attempts_remaining": 2,
      "current_step": 1,
      "steps": [
        {
          "step_id": "ID_VERIFICATION",
          "status": "COMPLETED",
          "attempts": 1,
          "started_at": "2026-08-18T12:00:00Z",
          "completed_at": "2026-08-18T12:01:00Z",
          "failure_reason": null,
          "requirements": $idRequirements
        },
        {
          "step_id": "FACE_LIVENESS",
          "status": "PENDING",
          "attempts": 0,
          "requirements": $livenessRequirements
        }
      ]
    }
""".trimIndent()

internal val livenessSessionBody = """
    {
      "liveness_session_id": "live-1",
      "region": "us-east-1",
      "credentials": {
        "access_key_id": "ASIA123",
        "secret_access_key": "shh",
        "session_token": "token-abc",
        "expiration": "2026-08-18T12:15:00Z"
      },
      "expires_at": "2026-08-18T12:15:00Z"
    }
""".trimIndent()

internal val idVerificationEnvelope = """
    {
      "step_id": "ID_VERIFICATION",
      "step_status": "COMPLETED",
      "failure_reason": null,
      "current_step": 1,
      "attempts_remaining": 2,
      "session_status": "STARTED",
      "session_progress": "STARTED"
    }
""".trimIndent()

internal val livenessStartEnvelope = """
    {
      "step_id": "FACE_LIVENESS",
      "step_status": "IN_PROGRESS",
      "current_step": 1,
      "attempts_remaining": 3,
      "session_status": "STARTED",
      "session_progress": "STARTED",
      "liveness": $livenessSessionBody
    }
""".trimIndent()

internal fun livenessCompleteEnvelope(
    passed: Boolean = true,
    stepStatus: String = "COMPLETED",
    currentStep: String = "null",
    attemptsRemaining: String = "2",
    failureReason: String? = null,
    failure: String = "null",
): String = """
    {
      "step_id": "FACE_LIVENESS",
      "step_status": "$stepStatus",
      "failure_reason": ${failureReason?.let { "\"$it\"" } ?: "null"},
      "failure": $failure,
      "current_step": $currentStep,
      "attempts_remaining": $attemptsRemaining,
      "session_status": "${if (currentStep == "null") "SUBMITTED" else "STARTED"}",
      "session_progress": "${if (currentStep == "null") "COMPLETED" else "STARTED"}",
      "liveness": {"status":"${if (passed) "SUCCEEDED" else "FAILED"}","confidence":${if (passed) "93.5" else "12.0"},"passed":$passed}
    }
""".trimIndent()

/** A 409 in each of the shapes the workflow endpoints produce. */
internal fun conflictBody(
    currentStep: String = "null",
    stepId: String? = null,
    failureReason: String? = null,
): String = buildString {
    append("""{"error":"Conflict"""")
    append(""","current_step":$currentStep""")
    stepId?.let { append(""","step_id":"$it"""") }
    failureReason?.let { append(""","failure_reason":"$it"""") }
    append("}")
}

internal val testUser = WorkflowUser(
    email = "ada@example.com",
    firstName = "Ada",
    lastName = "Lovelace",
    phone = "+15555550123",
)

/** Records what the poll loop asked to wait for, without waiting for it. */
internal class RecordingSleeper {
    val sleeps = mutableListOf<Duration>()
    val sleep: suspend (Duration) -> Unit = { duration -> sleeps += duration }
}

internal fun HttpTransportStub.workflowService(
    sleeper: RecordingSleeper = RecordingSleeper(),
): WorkflowService = WorkflowService(
    api = ApiClient(config = testConfig(), transport = this),
    pollSleeper = sleeper.sleep,
)

/** A state body with the given session fields and one ID-verification step. */
internal fun resumeStateBody(
    status: String,
    progress: String,
    stepStatus: String = "PENDING",
    attempts: Int = 0,
    currentStep: String = "0",
): String = """
    {
      "session_id": "sess-1",
      "status": "$status",
      "session_progress": "$progress",
      "current_step": $currentStep,
      "attempts_remaining": 2,
      "steps": [
        {
          "step_id": "ID_VERIFICATION",
          "status": "$stepStatus",
          "attempts": $attempts,
          "failure": null,
          "requirements": $idRequirements
        }
      ]
    }
""".trimIndent()
