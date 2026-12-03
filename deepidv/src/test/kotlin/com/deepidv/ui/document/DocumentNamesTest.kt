package com.deepidv.ui.document

import com.deepidv.R
import com.deepidv.classifier.DocumentClassCatalog
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.classifier.DocumentClassLabels
import com.deepidv.ui.localization.UiText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentNamesTest {

    @Test
    fun `every catalog class has a localized name`() {
        for (id in DocumentClassCatalog.kinds.keys) {
            assertNotNull(DocumentNames.label(id), id)
        }
    }

    @Test
    fun `every name the labels can return has a resource`() {
        for (id in DocumentClassCatalog.kinds.keys) {
            when (val name = DocumentClassLabels.name(id)) {
                is DocumentClassLabels.Name.Special ->
                    assertTrue(name.label in DocumentNames.nameResources, "$id ${name.label}")
                is DocumentClassLabels.Name.Regional ->
                    assertTrue(name.region in DocumentNames.nameResources, "$id ${name.region}")
                else -> Unit
            }
        }
    }

    @Test
    fun `name resources follow the generated key map`() {
        val rows = File("../tools/strings/key-map.tsv").readLines().filter { it.isNotBlank() }
            .map { it.split('\t') }.associate { it[0] to it[1] }
        val fields = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        assertTrue(DocumentNames.nameResources.isNotEmpty())
        for ((english, id) in DocumentNames.nameResources) {
            val key = rows[english]
            assertNotNull(key, "no key-map row for $english")
            assertEquals(key, fields[id], english)
        }
    }

    @Test
    fun `a regional name puts the region and the kind into the shared pattern`() {
        assertEquals(
            UiText.Res(
                R.string.deepidv_fmt_fmt,
                listOf(
                    UiText.Res(R.string.deepidv_ontario),
                    UiText.Res(R.string.deepidv_drivers_license_title),
                ),
            ),
            DocumentNames.label("ca_on_dl"),
        )
    }

    @Test
    fun `a special name and an unknown class`() {
        assertEquals(UiText.Res(R.string.deepidv_uk_driving_licence), DocumentNames.label("gb_dvla_dl"))
        assertNull(DocumentNames.label("nope"))
        assertEquals(UiText.Res(R.string.deepidv_passport), DocumentNames.title(DocumentClassKind.PASSPORT))
    }
}
