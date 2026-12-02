package com.deepidv.internal.models.workflow

import com.deepidv.DeepIDVException
import com.deepidv.WorkflowDocumentSlot
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads a `failure` object, leniently, exactly as iOS does.
 *
 * Nothing in it can fail the response it arrives in: anything that is not an
 * object reads as `null`, and each field that is missing or of the wrong type
 * falls back on its own (see [WorkflowFailure]).
 */
internal fun JsonElement?.toWorkflowFailure(): WorkflowFailure? {
    val obj = this as? JsonObject ?: return null
    val isRetryable = obj.booleanOrNull("retryable") ?: false
    return WorkflowFailure(
        code = obj.stringOrNull("code")?.let(WorkflowFailure::Code) ?: WorkflowFailure.Code.UNKNOWN,
        category = obj.stringOrNull("category")
            ?.let { raw -> WorkflowFailure.Category.entries.firstOrNull { it.name == raw } }
            ?: WorkflowFailure.Category.OTHER,
        userAction = obj.stringOrNull("user_action")
            ?.let { raw -> WorkflowFailure.UserAction.entries.firstOrNull { it.name == raw } }
            ?: if (isRetryable) WorkflowFailure.UserAction.RETRY_STEP else WorkflowFailure.UserAction.NONE,
        isRetryable = isRetryable,
        slot = obj.stringOrNull("slot")
            ?.let { raw -> WorkflowDocumentSlot.entries.firstOrNull { it.name == raw } },
        message = obj.stringOrNull("message") ?: "",
    )
}

/**
 * Reads a `session_failure` object.
 *
 * Strict where iOS is strict: a present session failure without a string `code`
 * is a malformed response. `step_id` and `failure` are optional.
 */
internal fun JsonElement?.toSessionFailure(): WorkflowSessionFailure? {
    if (this == null || this is JsonNull) return null
    val obj = this as? JsonObject
    val code = obj?.stringOrNull("code")
        ?: throw DeepIDVException.api("Failed to decode session_failure.")
    return WorkflowSessionFailure(
        code = WorkflowSessionFailure.Code(code),
        stepId = obj.stringOrNull("step_id")?.let(::WorkflowStepId),
        failure = obj["failure"].toWorkflowFailure(),
    )
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.booleanOrNull(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
