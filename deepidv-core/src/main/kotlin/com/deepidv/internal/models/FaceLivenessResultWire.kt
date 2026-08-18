package com.deepidv.internal.models

import com.deepidv.FaceLivenessResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The liveness result exactly as it comes off the wire.
 *
 * [confidence] defaults to absent because the key is omitted entirely until the
 * session resolves, and may stay omitted on a failure. [passed] always arrives:
 * the server owns the threshold comparison, so there is no shape of this
 * response where the SDK would have to work the verdict out for itself.
 *
 * [StatusWire] is a closed enum on purpose. The server already folds every
 * status it does not recognise into `IN_PROGRESS`, so a value the SDK has never
 * heard of means the contract moved, and failing the decode says so loudly
 * rather than guessing at a verdict.
 */
@Serializable
internal data class FaceLivenessResultWire(
    val status: StatusWire,
    val confidence: Double? = null,
    val passed: Boolean,
) {

    @Serializable
    internal enum class StatusWire {
        @SerialName("SUCCEEDED")
        SUCCEEDED,

        @SerialName("IN_PROGRESS")
        IN_PROGRESS,

        @SerialName("FAILED")
        FAILED,
    }
}

internal fun FaceLivenessResultWire.toResult(): FaceLivenessResult = FaceLivenessResult(
    status = when (status) {
        FaceLivenessResultWire.StatusWire.SUCCEEDED -> FaceLivenessResult.Status.SUCCEEDED
        FaceLivenessResultWire.StatusWire.IN_PROGRESS -> FaceLivenessResult.Status.IN_PROGRESS
        FaceLivenessResultWire.StatusWire.FAILED -> FaceLivenessResult.Status.FAILED
    },
    confidence = confidence,
    passed = passed,
)
