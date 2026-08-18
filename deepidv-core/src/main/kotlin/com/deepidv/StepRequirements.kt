package com.deepidv

/**
 * What a step needs before it can be submitted, as configured on the workflow.
 *
 * A step type the SDK has no reader for decodes as [Unsupported] rather than
 * failing: a workflow may legitimately contain a step this version was never
 * taught, and a session must stay readable when it does.
 *
 * Members are added in minor releases, so a `when` over this should carry an
 * `else` branch.
 */
sealed interface StepRequirements {

    /** Documents and a selfie, in the combination the workflow asks for. */
    data class IdVerification(val document: Document, val face: Face) : StepRequirements {

        /**
         * @param requireFrontOnly always `false` on a session or a state read —
         *   the decision is per document, from [frontOnlyDocumentTypes], not one
         *   flag for the whole step.
         * @param frontOnlyDocumentTypes the document values that have nothing on
         *   the reverse, so the back capture is skipped for them.
         * @param validIdTypes the accepted document values, in the workflow
         *   catalogue's own vocabulary rather than [DocumentType]'s.
         * @param validStates the issuing regions the workflow accepts.
         */
        data class Document(
            val requireFrontOnly: Boolean,
            val frontOnlyDocumentTypes: List<String>,
            val requireSecondaryId: Boolean,
            val requireTertiaryId: Boolean,
            val validIdTypes: List<String>,
            val validStates: List<String>,
        )

        /** @param faceFrontPhotoOnly whether the selfie is the only face image wanted. */
        data class Face(val faceFrontPhotoOnly: Boolean)
    }

    /**
     * The liveness challenge.
     *
     * Both fields are informational: the session the server mints decides the
     * challenge, and the threshold is applied server-side when the attempt is
     * scored. Neither is enforced on the device.
     */
    data class FaceLiveness(val challengeType: String, val confidenceThreshold: Int) : StepRequirements

    /** A step type this SDK version has no reader for. */
    data class Unsupported(val stepId: WorkflowStepId) : StepRequirements
}
