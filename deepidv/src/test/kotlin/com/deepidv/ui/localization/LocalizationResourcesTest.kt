package com.deepidv.ui.localization

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalizationResourcesTest {
    private val en = StringsXml.load("en")
    private val es = StringsXml.load("es")
    private val fr = StringsXml.load("fr")
    private val placeholder = Regex("%(\\d+\\$)?[a-z@]")

    @Test fun `every language has every line`() {
        assertEquals(296, en.strings.size)
        assertEquals(2, en.plurals.size)
        for (other in listOf(es, fr)) {
            assertEquals(en.strings.keys, other.strings.keys)
            assertEquals(en.plurals.keys, other.plurals.keys)
        }
        assertTrue(en.strings.keys.all { it.startsWith("deepidv_") })
    }

    @Test fun `every language has the same placeholders`() {
        for (other in listOf(es, fr)) for ((name, text) in en.strings)
            assertEquals(
                placeholder.findAll(text).map { it.value }.sorted().toList(),
                placeholder.findAll(other.strings.getValue(name)).map { it.value }.sorted().toList(),
                name,
            )
    }

    @Test fun `placeholders are positional and Android-style`() {
        for (file in listOf(en, fr, es)) (file.strings.values + file.plurals.values.flatMap { it.values })
            .flatMap { t -> placeholder.findAll(t).map { it.value } }
            .forEach { assertTrue(Regex("%\\d+\\$[sd]").matches(it), it) }
    }

    @Test fun `apostrophes and quotes are escaped`() {
        for (file in listOf(en, es, fr))
            assertFalse(Regex("(?<!\\\\)['\"](?![^<]*>)").containsMatchIn(file.raw.substringAfter("<resources>")))
    }

    @Test fun `lines come back in their language`() {
        assertEquals("Try again", en.strings["deepidv_try_again"])
        assertEquals("Reintentar", es.strings["deepidv_try_again"])
        assertEquals("Réessayer", fr.strings["deepidv_try_again"])
        assertEquals(
            "Il vous reste 3 tentatives",
            String.format(Locale.FRENCH, fr.plurals.getValue("deepidv_attempts_left").getValue("other"), 3),
        )
        assertEquals(
            "Licencia de conducir (Ontario)",
            String.format(Locale.forLanguageTag("es"), es.strings.getValue("deepidv_fmt_fmt"), "Ontario", "Licencia de conducir"),
        )
    }

    // Spanish and French have a `many` form iOS's catalog doesn't: it reads as `other`.
    @Test fun `every Spanish and French plural reads many as other`() {
        for (file in listOf(es, fr)) for ((name, forms) in file.plurals)
            assertEquals(forms["other"], forms["many"], name)
    }

    @Test fun `plurals keep the iOS wording for one`() {
        assertEquals(
            mapOf("one" to "%1\$d attempt left", "other" to "%1\$d attempts left"),
            en.plurals["deepidv_attempts_left"],
        )
        assertEquals(
            mapOf("one" to "Te queda %1\$d intento", "many" to "Te quedan %1\$d intentos", "other" to "Te quedan %1\$d intentos"),
            es.plurals["deepidv_attempts_left"],
        )
        assertEquals(
            mapOf("one" to "%1\$d tentative restante", "many" to "%1\$d tentatives restantes", "other" to "%1\$d tentatives restantes"),
            fr.plurals["deepidv_attempts_remaining"],
        )
    }
}
