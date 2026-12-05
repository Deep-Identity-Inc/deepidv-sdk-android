package com.deepidv.ui.localization

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Reads one of the module's generated `strings.xml` files straight off disk so
 * JVM tests can check the resources without Robolectric. Unit tests run with
 * the module directory (`deepidv/`) as the working directory.
 */
internal class StringsXml private constructor(
    val strings: Map<String, String>,
    val plurals: Map<String, Map<String, String>>,
    val raw: String,
) {
    companion object {
        fun load(language: String): StringsXml {
            val folder = if (language == "en") "values" else "values-$language"
            val file = File("src/main/res/$folder/strings.xml")
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val root = document.documentElement
            val strings = linkedMapOf<String, String>()
            val plurals = linkedMapOf<String, Map<String, String>>()
            for (element in root.childElements()) when (element.tagName) {
                "string" -> strings[element.getAttribute("name")] = unescape(element.textContent)
                "plurals" -> plurals[element.getAttribute("name")] = element.childElements()
                    .associate { it.getAttribute("quantity") to unescape(it.textContent) }
            }
            return StringsXml(strings, plurals, file.readText())
        }

        // Android resource escapes: \' \" \\ and a leading \@ or \?.
        private fun unescape(text: String): String =
            text.replace(Regex("""\\(['"\\@?])""")) { it.groupValues[1] }

        private fun Element.childElements(): List<Element> =
            (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()
    }
}
