package com.devxrohan.nuvora

import java.util.Locale

internal val appLanguageTags = listOf(
    "en", "ar", "ar-apc", "as", "az", "be", "bg", "bn", "cs", "de", "el", "es", "fr", "gu", "he",
    "hi", "hr", "hu", "id", "it", "ja", "kn", "ko", "lv", "mk", "ml", "mr", "nl", "pa", "pl",
    "pt", "pt-BR", "ro", "ru", "sv", "ta", "te", "tr", "uk", "ur", "vi", "zh", "zh-Hant",
)

private val supportedLanguageTags = appLanguageTags.associateBy { Locale.forLanguageTag(it).toLanguageTag() }
private val traditionalRegions = setOf("TW", "HK", "MO")

internal fun resolveAppLanguage(saved: String?, deviceLocales: List<Locale>): String {
    if (saved != null) return appLanguageMatch(Locale.forLanguageTag(saved.replace('_', '-'))) ?: "en"
    return deviceLocales.firstNotNullOfOrNull(::appLanguageMatch) ?: "en"
}

private fun appLanguageMatch(locale: Locale): String? {
    val language = locale.language
    if (language.isEmpty()) return null
    return supportedLanguageTags[locale.toLanguageTag()]
        ?: locale.script.takeIf(String::isNotEmpty)?.let { supportedLanguageTags["$language-$it"] }
        ?: locale.country.takeIf(String::isNotEmpty)?.let { supportedLanguageTags["$language-$it"] }
        ?: "zh-Hant".takeIf { language == "zh" && locale.script.isEmpty() && locale.country in traditionalRegions }
        ?: supportedLanguageTags[language]
}

internal fun appLanguageOptions(): List<Pair<String, String>> = appLanguageTags.map { tag ->
    val locale = Locale.forLanguageTag(tag)
    tag to if (tag == "ar-apc") "العربية (الشامية)" else locale.getDisplayName(locale)
}.sortedBy { it.second }
