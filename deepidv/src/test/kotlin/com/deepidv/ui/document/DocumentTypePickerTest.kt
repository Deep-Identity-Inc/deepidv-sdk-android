package com.deepidv.ui.document

import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// iOS DocumentTypePickerTests.swift. `phase5ViewsInstantiate` is not ported: it
// only builds the views, which needs a Compose runtime the JVM tests don't have.
// On-device check instead: the picker, the capture overlay and the scanner
// screen open without crashing (Task 23 checklist).
class DocumentTypePickerTest {

    @Test
    fun `picker offers exactly the three pickable types`() {
        // The picker surfaces every type but AUTO: capture must know the side
        // count up front, so AUTO is headless-only.
        assertEquals(listOf(DocumentType.PASSPORT, DocumentType.ID_CARD, DocumentType.DRIVERS_LICENSE), DocumentType.pickable)
        assertFalse(DocumentType.AUTO in DocumentType.pickable)
    }

    @Test
    fun `picker titles are human readable`() {
        assertEquals(UiText.Res(R.string.deepidv_passport), DocumentType.PASSPORT.pickerTitle())
        assertEquals(UiText.Res(R.string.deepidv_id_card), DocumentType.ID_CARD.pickerTitle())
        assertEquals(UiText.Res(R.string.deepidv_drivers_license), DocumentType.DRIVERS_LICENSE.pickerTitle())
        assertEquals(UiText.Res(R.string.deepidv_automatic), DocumentType.AUTO.pickerTitle())
    }

    @Test
    fun `no two options read the same`() {
        val titles = DocumentType.entries.map { it.pickerTitle() }
        val details = DocumentType.entries.map { it.pickerDetail() }

        assertEquals(titles.size, titles.toSet().size)
        assertEquals(details.size, details.toSet().size)
    }

    @Test
    fun `each option explains itself`() {
        assertEquals(UiText.Res(R.string.deepidv_scan_the_photo_page), DocumentType.PASSPORT.pickerDetail())
        assertEquals(UiText.Res(R.string.deepidv_government_issued_photo_id), DocumentType.ID_CARD.pickerDetail())
        assertEquals(UiText.Res(R.string.deepidv_issued_by_a_province_or_state), DocumentType.DRIVERS_LICENSE.pickerDetail())
        assertEquals(UiText.Res(R.string.deepidv_any_photo_id), DocumentType.AUTO.pickerDetail())
    }
}
