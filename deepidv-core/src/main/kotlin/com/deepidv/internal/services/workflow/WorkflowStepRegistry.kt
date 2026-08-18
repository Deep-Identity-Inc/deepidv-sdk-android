package com.deepidv.internal.services.workflow

import com.deepidv.DeepIDVException
import com.deepidv.StepRequirements
import com.deepidv.WorkflowStepId
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.workflow.steps.FaceLivenessWorkflowStep
import com.deepidv.internal.services.workflow.steps.IdVerificationStep
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Everything the SDK knows about one kind of step, in one place.
 *
 * A step type is defined by the file that owns it — its configuration shape, how
 * to read it, and the typed submission that goes with it — rather than by a
 * switch somewhere central that every new type has to be threaded through.
 */
internal interface WorkflowStepDefinition {
    /** The id this definition answers for. */
    val stepId: WorkflowStepId

    /** Reads this step's configuration, or throws if it is not the shape it should be. */
    fun decodeRequirements(json: JsonElement): StepRequirements
}

/**
 * The step types this SDK version can read.
 *
 * Steps that can't be read is not an error here. Workflows are configured server-side and
 * may legitimately contain a type added after a given release; refusing to decode
 * the session it appears in would take a whole run down over a step the person
 * may never even reach. The decision about what to *do* with an unreadable step
 * belongs to the screen, which has somewhere to report it.
 */
internal object WorkflowStepRegistry {

    val entries: Map<WorkflowStepId, WorkflowStepDefinition> = listOf(
        IdVerificationStep,
        FaceLivenessWorkflowStep,
    ).associateBy { it.stepId }

    /**
     * Resolves [json] against [stepId].
     *
     * An unregistered type, or a registered one with no configuration at all,
     * comes back as unsupported. A registered type whose configuration will not
     * read does throw: the SDK claims to know that shape, so failing to read it
     * is a contract break rather than something to shrug off.
     */
    fun decodeRequirements(stepId: WorkflowStepId, json: JsonElement?): StepRequirements {
        val definition = entries[stepId] ?: return StepRequirements.Unsupported(stepId)
        if (json == null || json is JsonNull) return StepRequirements.Unsupported(stepId)
        return definition.decodeRequirements(json)
    }
}

/** Reads a step's configuration, reporting a shape mismatch the way any bad body is. */
internal inline fun <reified T> decodeRequirementsBody(stepId: WorkflowStepId, json: JsonElement): T =
    try {
        DeepIDVJson.decodeFromJsonElement<T>(json)
    } catch (e: IllegalArgumentException) {
        throw DeepIDVException.api(
            "Failed to decode requirements for workflow step '${stepId.value}'.",
            cause = e,
        )
    }
