package com.deepidv.ui.localization

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Assume.assumeTrue

/**
 * Checks the generated resources against the iOS tables they come from. Runs
 * only where the sibling `deepidv-sdk-swift` checkout exists.
 */
class IosStringsParityTest {
    private val iosResources = File("../../deepidv-sdk-swift/Sources/DeepIDV/Resources")
    private val line = Regex("^\"(.*)\" = \"(.*)\";$")

    @Test fun `android strings match the iOS tables`() {
        assumeTrue(iosResources.isDirectory)
        val rows = File("../tools/strings/key-map.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }
        assertEquals(300, rows.size)
        assertEquals(300, rows.map { it[1] to it[2] }.toSet().size)

        for (language in listOf("en", "es", "fr")) {
            val ios = File(iosResources, "$language.lproj/Localizable.strings").readLines()
                .mapNotNull { line.find(it) }.associate { it.groupValues[1] to it.groupValues[2] }
            val xml = StringsXml.load(language)
            for ((key, name, kind) in rows) {
                val text = ios.getValue(key)
                when (kind) {
                    "string" -> assertEquals(android(text), xml.strings[name], "$language $key")
                    "plural-one" -> assertEquals(
                        text.replaceFirst(Regex("(?<![0-9])1(?![0-9])"), "%1\\\$d"),
                        xml.plurals.getValue(name)["one"],
                        "$language $key",
                    )
                    "plural-other" -> assertEquals(
                        text.replace("%d", "%1\$d"),
                        xml.plurals.getValue(name)["other"],
                        "$language $key",
                    )
                    else -> error("unknown kind $kind")
                }
            }
        }
    }

    private fun android(ios: String): String = ios
        .replace(Regex("%(\\d+)\\$@"), "%$1\\\$s")
        .replace("%@", "%1\$s")
        .replace("%d", "%1\$d")
}
