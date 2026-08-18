package com.deepidv

/**
 * The person a workflow session is opened for.
 *
 * Field formats are the server's to judge: a malformed email or phone comes back
 * as a [DeepIDVException.Kind.VALIDATION] rather than being second-guessed here,
 * so the SDK and the API can never disagree about what is acceptable.
 *
 * @param externalId your own identifier for this person, echoed back on the
 *   session so a run can be reconciled against your records.
 */
data class WorkflowUser(
    val email: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val externalId: String? = null,
)
