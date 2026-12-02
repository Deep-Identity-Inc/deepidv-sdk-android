package com.deepidv.ui.localization

import com.deepidv.DeepIDVLanguage

/** Picks which [DeepIDVLanguage] the SDK's screens speak. */
internal object DeepIDVLocalization {
    /**
     * The first of the device's language [tags] (BCP-47 or underscore style, any case) that the SDK
     * has a translation for; English when none match.
     */
    fun preferred(tags: List<String>): DeepIDVLanguage {
        for (tag in tags) {
            val code = tag.substringBefore('-').substringBefore('_').lowercase()
            DeepIDVLanguage.entries.firstOrNull { it.tag == code }?.let { return it }
        }
        return DeepIDVLanguage.ENGLISH
    }

    /** The host's [explicit] choice, else the [inherited] one from an outer SDK root, else the device's. */
    fun effective(
        explicit: DeepIDVLanguage?,
        inherited: DeepIDVLanguage?,
        deviceTags: List<String>,
    ): DeepIDVLanguage = explicit ?: inherited ?: preferred(deviceTags)
}
