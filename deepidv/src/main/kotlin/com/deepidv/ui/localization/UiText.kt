package com.deepidv.ui.localization

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * Applicant-facing text, always backed by a resource so it follows the SDK's language.
 * There is deliberately no raw-string variant: server and developer text is never shown.
 * An element of `args` that is itself a [UiText] is resolved first.
 */
internal sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    data class Plural(
        @PluralsRes val id: Int,
        val count: Int,
        val args: List<Any> = listOf(count),
    ) : UiText
}

private fun List<Any>.resolved(resources: Resources): Array<Any> =
    map { if (it is UiText) it.resolve(resources) else it }.toTypedArray()

internal fun UiText.resolve(resources: Resources): String = when (this) {
    is UiText.Res ->
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args.resolved(resources))
    is UiText.Plural -> resources.getQuantityString(id, count, *args.resolved(resources))
}

@Composable
internal fun UiText.resolve(): String = resolve(LocalContext.current.resources)
