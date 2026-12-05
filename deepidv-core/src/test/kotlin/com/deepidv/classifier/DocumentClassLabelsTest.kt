package com.deepidv.classifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentClassLabelsTest {
    @Test
    fun `a regional licence is named by its region`() {
        assertEquals("Ontario Driver's License", DocumentClassLabels.label("ca_on_dl"))
        assertEquals("British Columbia Driver's License", DocumentClassLabels.label("ca_bc_dl_bcsc"))
        assertEquals("Alberta Driver's License", DocumentClassLabels.label("ca_ab_dl_2026"))
    }

    @Test
    fun `a US license is spelled the US way`() {
        assertEquals("Texas Driver's License", DocumentClassLabels.label("us_tx_dl"))
        assertEquals("District of Columbia Driver's License", DocumentClassLabels.label("us_dc_dl"))
    }

    @Test
    fun `special classes have their own names`() {
        assertEquals("UK Driving Licence", DocumentClassLabels.label("gb_dvla_dl"))
        assertEquals("UK Provisional Driving Licence", DocumentClassLabels.label("gb_dvla_dl_prov"))
        assertEquals("Canadian Forces ID", DocumentClassLabels.label("ca_dnd_ndi20"))
        assertEquals("US Passport", DocumentClassLabels.label("us_passport_book"))
    }

    @Test
    fun `other kinds take their region too`() {
        assertEquals("Ontario Health Card", DocumentClassLabels.label("ca_on_hc"))
        assertEquals("Manitoba ID Card", DocumentClassLabels.label("ca_mb_id"))
        assertEquals("Prince Edward Island Health Card", DocumentClassLabels.label("ca_pei_hc"))
    }

    @Test
    fun `classifier v17 classes are named`() {
        assertEquals("Brazil ID Card", DocumentClassLabels.label("br_id"))
        assertEquals("Argentina Driver's License", DocumentClassLabels.label("ar_dl"))
        assertEquals("Dominican Republic ID Card", DocumentClassLabels.label("do_id"))
        assertEquals("El Salvador Driver's License", DocumentClassLabels.label("sv_dl"))
        assertEquals("Puerto Rico Driver's License", DocumentClassLabels.label("us_pr_dl"))
        assertEquals("UK Passport", DocumentClassLabels.label("gb_passport"))
        assertEquals("US Passport Card", DocumentClassLabels.label("us_passport_card"))
        assertEquals("Canadian Permanent Resident Card", DocumentClassLabels.label("ca_pr_card"))
        assertEquals("Nigeria NIN Slip", DocumentClassLabels.label("ng_nin"))
    }

    @Test
    fun `an unlisted country is not named after its code`() {
        assertNull(DocumentClassLabels.name("zz_id"), "no kind, no name")
    }

    @Test
    fun `every known class has a name`() {
        for (id in DocumentClassCatalog.kinds.keys) {
            val label = assertNotNull(DocumentClassLabels.label(id), id)
            assertTrue(label.isNotEmpty(), id)
            assertFalse(label.contains("_"), id)
        }
    }

    @Test
    fun `an unknown class has no name`() {
        assertNull(DocumentClassLabels.label("xx_unknown_dl"))
        assertNull(DocumentClassLabels.label("no_id"))
    }
}
