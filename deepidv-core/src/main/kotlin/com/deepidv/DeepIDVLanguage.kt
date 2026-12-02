package com.deepidv

/**
 * The language of the SDK's screens.
 *
 * A `when` over this should carry an `else` branch: more languages may be added.
 *
 * @property tag the two-letter language code.
 */
enum class DeepIDVLanguage(val tag: String) {
    ENGLISH("en"),
    SPANISH("es"),
    FRENCH("fr"),
}
