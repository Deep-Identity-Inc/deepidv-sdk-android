package com.deepidv.ui.workflow.steps

import com.deepidv.DeepIDVException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceLivenessStepPlaceholderTest {

    @Test
    fun `the placeholder fails the step as a validation error`() {
        val error = faceLivenessNotYetSupported()

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertTrue(
            error.message.orEmpty().contains("not yet supported"),
            "unexpected message: ${error.message}",
        )
    }
}
