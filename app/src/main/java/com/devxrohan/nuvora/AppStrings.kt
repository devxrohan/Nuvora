package com.devxrohan.nuvora

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalResources

internal val LocalAppResources = compositionLocalOf<Resources?> { null }

@Composable
internal fun appStringResource(@StringRes id: Int): String =
    (LocalAppResources.current ?: LocalResources.current).getString(id)

@Composable
internal fun appStringResource(@StringRes id: Int, vararg args: Any): String =
    (LocalAppResources.current ?: LocalResources.current).getString(id, *args)

@Composable
internal fun appPluralStringResource(@PluralsRes id: Int, quantity: Int, vararg args: Any): String =
    (LocalAppResources.current ?: LocalResources.current).getQuantityString(id, quantity, *args)

@Composable
internal fun appTranslatedText(text: String): String =
    bundledUiLabels[text]?.let { appStringResource(it) } ?: text

@Composable
internal fun appTranslatedFormat(text: String, vararg args: Any?): String {
    val resources = LocalAppResources.current ?: LocalResources.current
    val translated = appTranslatedText(text)
    return runCatching { String.format(resources.configuration.locales[0], translated, *args) }
        .getOrElse { String.format(text, *args) }
}

@Composable
internal fun localizedDiscoveryMessage(message: String): String = when (message) {
    "Couldn't match this title to TMDB." -> appStringResource(R.string.ui_extra_title_match_failed, "TMDB")
    "Couldn't match this title to Stremio." -> appStringResource(R.string.ui_extra_title_match_failed, "Stremio")
    "Couldn't load Nuvio links." -> appStringResource(R.string.ui_extra_links_load_failed, "Nuvio")
    "Couldn't load Stremio links." -> appStringResource(R.string.ui_extra_links_load_failed, "Stremio")
    "No enabled Nuvio scraper supports this title." -> appStringResource(R.string.app_text_no_scrapers)
    "These Nuvio providers require verification." -> appStringResource(R.string.ui_extra_verify_still_required)
    "Some Nuvio providers require verification. No sources were found." ->
        appStringResource(R.string.ui_extra_verify_still_required) + " · " + appStringResource(R.string.app_text_no_playback_sources)
    "All Nuvio scrapers failed to finish.", "Some Nuvio scrapers failed. The others found no sources." ->
        appStringResource(R.string.ui_extra_links_load_failed, "Nuvio")
    "The enabled Nuvio scrapers found no sources." -> appStringResource(R.string.app_text_no_playback_sources)
    else -> appTranslatedText(message)
}
