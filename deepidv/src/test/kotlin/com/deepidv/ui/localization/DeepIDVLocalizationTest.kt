package com.deepidv.ui.localization

import com.deepidv.DeepIDVLanguage.ENGLISH
import com.deepidv.DeepIDVLanguage.FRENCH
import com.deepidv.DeepIDVLanguage.SPANISH
import kotlin.test.Test
import kotlin.test.assertEquals

class DeepIDVLocalizationTest {
    @Test fun `the device language picks the first one we have`() {
        assertEquals(FRENCH, DeepIDVLocalization.preferred(listOf("fr-CA", "en-US")))
        assertEquals(SPANISH, DeepIDVLocalization.preferred(listOf("de-DE", "es-ES", "en")))
        assertEquals(SPANISH, DeepIDVLocalization.preferred(listOf("es_MX")))
        assertEquals(ENGLISH, DeepIDVLocalization.preferred(listOf("de-DE", "ja-JP")))
        assertEquals(ENGLISH, DeepIDVLocalization.preferred(emptyList()))
    }

    @Test fun `odd tags still resolve`() {
        assertEquals(SPANISH, DeepIDVLocalization.preferred(listOf("zh-Hant-TW", "ES")))
        assertEquals(FRENCH, DeepIDVLocalization.preferred(listOf("", "-", "fr_CA")))
    }

    @Test fun `an explicit language beats the inherited one which beats the device`() {
        assertEquals(FRENCH, DeepIDVLocalization.effective(FRENCH, SPANISH, listOf("en")))
        assertEquals(SPANISH, DeepIDVLocalization.effective(null, SPANISH, listOf("fr")))
        assertEquals(FRENCH, DeepIDVLocalization.effective(null, null, listOf("fr-FR")))
    }
}
