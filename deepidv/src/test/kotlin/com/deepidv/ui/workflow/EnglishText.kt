package com.deepidv.ui.workflow

import com.deepidv.R
import com.deepidv.ui.localization.StringsXml
import com.deepidv.ui.localization.UiText
import java.util.Locale

private val englishStrings: Map<String, String> by lazy { StringsXml.load("en").strings }

private val stringNamesById: Map<Int, String> by lazy {
    R.string::class.java.fields.associate { it.getInt(null) to it.name }
}

/** The English line a [UiText.Res] resolves to, read from the generated `values/strings.xml`. */
internal fun english(text: UiText): String = when (text) {
    is UiText.Res -> {
        val name = checkNotNull(stringNamesById[text.id]) { "No R.string for id ${text.id}" }
        val template = checkNotNull(englishStrings[name]) { "No English line for $name" }
        if (text.args.isEmpty()) {
            template
        } else {
            String.format(
                Locale.US,
                template,
                *text.args.map { if (it is UiText) english(it) else it }.toTypedArray(),
            )
        }
    }
    is UiText.Plural -> error("Plurals are not used by failure copy")
}
