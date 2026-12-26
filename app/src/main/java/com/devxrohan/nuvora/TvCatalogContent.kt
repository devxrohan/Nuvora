package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember

internal val LocalFilterExplicitContent = compositionLocalOf { true }

@Composable
internal fun filterExplicitContentEnabled(): Boolean = LocalFilterExplicitContent.current

private val explicitTypes = setOf("nsfw", "adult", "porn", "pornography", "explicit", "hentai",
    "adultvideo", "adultvideos", "adultcontent", "adultmovies", "xxx", "xrated", "sexuallyexplicit")
private val explicitTitle = Regex(
    """(?i)(?:^\s*(?:\[(?:nsfw|porn|xxx)\]|(?:porn|nsfw|xxx)\s*[:|–-]))|\b(?:nude\s+ass|hardcore\s+porn|adult\s+scene\s+compilation|porn(?:ographic)?\s+(?:videos?|clips?|scenes?)|sex\s+tapes?\s+compilation)\b""",
)
private val explicitPath = Regex("""(?i)/(?:porn|pornography|xxx|nsfw|hentai|adult-videos?)(?:/|$)""")

internal fun explicitCategory(value: String?): Boolean =
    value.orEmpty().lowercase().filter(Char::isLetterOrDigit) in explicitTypes

internal fun hasExplicitCatalogContent(item: Any?): Boolean = when (item) {
    is Pair<*, *> -> hasExplicitCatalogContent(item.first)
    is String -> explicitCategory(item) || explicitTitle.containsMatchIn(item)
    is ProviderTitle -> item.isAdult || explicitCategory(item.contentType) ||
        explicitTitle.containsMatchIn(item.name) || explicitPath.containsMatchIn(item.url.substringBefore('?'))
    is TmdbTitle -> explicitCategory(item.searchContentType) || explicitTitle.containsMatchIn(item.title) ||
        item.originalTitle?.let(explicitTitle::containsMatchIn) == true
    is AddonMedia -> explicitCategory(item.type) || hasExplicitCatalogContent(item.item)
    is CatalogRow -> explicitCategory(item.catalog.type) || explicitCategory(item.catalog.name) ||
        explicitCategory(item.catalog.id)
    is CatalogSearchFilter -> item == CatalogSearchFilter.Adult
    is MediaItem -> item.isAdult || explicitCategory(item.addonType) || explicitCategory(item.syncData["providerContentType"]) ||
        item.tags.any(::explicitCategory) || explicitTitle.containsMatchIn(item.title) ||
        (item.source == "cloudstream" && explicitPath.containsMatchIn(item.url.substringBefore('?')))
    is HistoryItem -> hasExplicitCatalogContent(item.item)
    is SyncProgressItem -> hasExplicitCatalogContent(item.title)
    is DownloadEntry -> hasExplicitCatalogContent(item.item)
    is StudioPick -> hasExplicitCatalogContent(item.title)
    else -> false
}

@Composable
internal fun <T> List<T>.visibleCatalogTitles(): List<T> {
    val enabled = filterExplicitContentEnabled()
    return remember(this, enabled) { if (enabled) filterNot(::hasExplicitCatalogContent) else this }
}
