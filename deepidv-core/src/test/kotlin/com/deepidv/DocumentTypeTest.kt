package com.deepidv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DocumentTypeTest {

    @Test
    fun `each type sends the spelling the contract expects`() {
        assertEquals("passport", DocumentType.PASSPORT.wireValue)
        assertEquals("national_id", DocumentType.ID_CARD.wireValue)
        assertEquals("drivers_license", DocumentType.DRIVERS_LICENSE.wireValue)
        assertEquals("auto", DocumentType.AUTO.wireValue)
    }

    @Test
    fun `only a passport is captured front-only`() {
        assertEquals(CaptureMode.FRONT_ONLY, DocumentType.PASSPORT.captureMode)
        assertEquals(CaptureMode.FRONT_AND_BACK, DocumentType.ID_CARD.captureMode)
        assertEquals(CaptureMode.FRONT_AND_BACK, DocumentType.DRIVERS_LICENSE.captureMode)
        assertEquals(CaptureMode.FRONT_AND_BACK, DocumentType.AUTO.captureMode)
    }

    @Test
    fun `the picker offers the three concrete types and not auto`() {
        assertEquals(
            listOf(DocumentType.PASSPORT, DocumentType.ID_CARD, DocumentType.DRIVERS_LICENSE),
            DocumentType.pickable,
        )
        assertFalse(DocumentType.AUTO in DocumentType.pickable)
    }
}
