package com.deepidv.ui.document

import com.deepidv.DocumentType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DocumentTypePickerTest {

    @Test
    fun `the picker offers exactly the three concrete documents`() {
        assertEquals(3, DocumentType.pickable.size)
        assertFalse(DocumentType.AUTO in DocumentType.pickable)
    }

    @Test
    fun `each offered document has a title a person would recognise`() {
        assertEquals("Passport", DocumentType.PASSPORT.pickerTitle())
        assertEquals("ID card", DocumentType.ID_CARD.pickerTitle())
        assertEquals("Driver's license", DocumentType.DRIVERS_LICENSE.pickerTitle())
    }

    @Test
    fun `no two options read the same`() {
        val titles = DocumentType.pickable.map { it.pickerTitle() }

        assertEquals(titles.size, titles.toSet().size)
        assertTrue(titles.none { it.isBlank() })
    }
}
