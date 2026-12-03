package com.deepidv.ui.localization

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.deepidv.DeepIDVLanguage
import com.deepidv.R
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** The language resolved by the nearest enclosing SDK root, or null outside one. */
internal val LocalDeepIDVLanguage: ProvidableCompositionLocal<DeepIDVLanguage?> =
    staticCompositionLocalOf { null }

private val warnedAboutStrippedLocales = AtomicBoolean(false)

/** True when [language] is Spanish/French yet [tryAgain] is still the English text (host stripped our locales). */
internal fun localeLooksStripped(language: DeepIDVLanguage, tryAgain: String): Boolean =
    (language == DeepIDVLanguage.SPANISH || language == DeepIDVLanguage.FRENCH) && tryAgain == "Try again"

/**
 * Draws [content] with SDK resources in the effective language (explicit [language], else the
 * enclosing root's, else the device's). Language is per client, a deliberate deviation from iOS's
 * global last-client-wins; the host app's own locale and resources are untouched. The context is a
 * [ContextWrapper] (not the raw configuration context) so Activity unwrapping, permission launchers
 * and CameraX keep working.
 */
@Composable
internal fun LocalizedDeepIDVContent(language: DeepIDVLanguage?, content: @Composable () -> Unit) {
    val baseContext = LocalContext.current
    val baseConfig = LocalConfiguration.current
    val deviceTags = (0 until baseConfig.locales.size()).map { baseConfig.locales[it].toLanguageTag() }
    val effective = DeepIDVLocalization.effective(language, LocalDeepIDVLanguage.current, deviceTags)

    @SuppressLint("AppBundleLocaleChanges") // host must disable language splits; see README › Languages
    val config = remember(baseConfig, effective) {
        Configuration(baseConfig).apply {
            setLocales(LocaleList(Locale.forLanguageTag(effective.tag)))
        }
    }
    val context = remember(baseContext, config) {
        val localized = baseContext.createConfigurationContext(config).resources
        object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = localized
        } as Context
    }

    LaunchedEffect(effective) {
        if (localeLooksStripped(effective, context.resources.getString(R.string.deepidv_try_again)) &&
            warnedAboutStrippedLocales.compareAndSet(false, true)
        ) {
            Log.w(
                "DeepIDV",
                "Spanish/French strings missing — the host build filters locales " +
                    "(localeFilters/resConfigs) or ships Play language splits. See README › Languages.",
            )
        }
    }

    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides config,
        LocalResources provides context.resources,
        LocalDeepIDVLanguage provides effective,
        content = content,
    )
}
