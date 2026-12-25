package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember

internal val LocalShowExplicitTvCatalogContent = compositionLocalOf { false }

@Composable
internal fun hideExplicitTvCatalogContent(): Boolean =
    usesTelevisionLayout() && !LocalShowExplicitTvCatalogContent.current

private val explicitTypes = setOf("nsfw", "adult", "porn", "pornography", "explicit")
private val explicitTitle = Regex(
    """(?i)(?:^\s*(?:\[(?:nsfw|porn|xxx)\]|(?:porn|nsfw)\s*[:|–-]))|\b(?:nude\s+ass|hardcore\s+porn|adult\s+scene\s+compilation)\b""",
)

private fun isExplicit(title: String, type: String?): Boolean =
    type?.trim()?.lowercase() in explicitTypes || explicitTitle.containsMatchIn(title)

internal fun hasExplicitCatalogContent(item: Any?): Boolean = when (item) {
    is Pair<*, *> -> hasExplicitCatalogContent(item.first)
    is ProviderTitle -> isExplicit(item.name, item.contentType)
    is TmdbTitle -> isExplicit(item.title, item.searchContentType)
    is AddonMedia -> item.item.isAdult || isExplicit(item.item.title, item.type)
    else -> false
}

@Composable
internal fun <T> List<T>.visibleTvCatalogTitles(): List<T> {
    val hideExplicit = hideExplicitTvCatalogContent()
    return remember(this, hideExplicit) { if (hideExplicit) filterNot(::hasExplicitCatalogContent) else this }
}
