package com.devxrohan.nuvora

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal fun List<HistoryItem>.resumeEntry(parentUrls: List<String>): HistoryItem? =
    firstOrNull { entry ->
        (entry.item.parentPlaybackUrl in parentUrls || entry.detailParentUrl?.let(parentUrls::contains) == true) &&
            entry.item.kind != MediaKind.livestream &&
            (entry.position > 0 && entry.progress < EPISODE_WATCHED_FRACTION ||
                entry.position == 0L && entry.episode != null && entry.resumeEpisodeToken != null)
    }

internal fun HistoryItem.catalogEpisodeSelection(): TmdbEpisodeSelection? {
    val number = episode ?: item.playbackEpisode ?: return null
    val seasonNumber = season ?: item.playbackSeason ?: return null
    val name = episodeTitle ?: "Episode $number"
    return TmdbEpisodeSelection(
        TmdbSeason(seasonNumber, "Season $seasonNumber"),
        TmdbEpisode(number, name, null, episodePosterUrl, null, null),
    )
}

internal fun HistoryItem.savedStream(): StreamResult? =
    stream ?: lastStreamUrl?.takeIf(String::isNotBlank)?.let { StreamResult(it, "Last played") }

internal fun HistoryItem.parentItem(): MediaItem {
    val media = item
    val suffix = episodeTitle?.let { " · $it" }
    val display = when {
        media.url == media.parentPlaybackUrl -> media.title
        suffix != null && media.title.endsWith(suffix) -> media.title.removeSuffix(suffix)
        else -> media.title.substringBeforeLast(" · ")
    }
    return media.copy(url = media.parentPlaybackUrl, title = display,
        playbackEpisode = null, playbackSeason = null, playbackParentUrl = null)
}

internal fun HistoryItem.resumeEpisode(episodes: List<MediaEpisode>): MediaEpisode? {
    val targetSeason = season ?: item.playbackSeason
    val targetNumber = episode ?: item.playbackEpisode
    val token = resumeEpisodeToken
    if (token != null) {
        episodes.firstOrNull { it.url == token &&
            (targetSeason == null || it.season == targetSeason) &&
            (targetNumber == null || it.episode == targetNumber)
        }?.let { return it }
    }
    if (targetSeason == null || targetNumber == null || targetNumber <= 0) return null
    return episodes.filter { it.season == targetSeason && it.episode == targetNumber }.singleOrNull()
}

internal fun StreamResult.isUnencrypted() = drmKey == null && drmKid == null && licenseUrl == null && drmScheme == null

internal suspend fun resolveHistoryPlayback(
    entry: HistoryItem,
    providers: ProviderRepository,
    providerCatalog: ProviderCatalog,
    addons: AddonRepository,
    downloads: DownloadRepository,
    preference: QualityPreference,
    filter: QualityFilterMode,
): PlaybackLaunch? {
    val saved = entry.savedStream()
    val local = attemptResume { downloads.entries().findForItem(entry.item.url)?.offlineStream() }
    if (local != null) return PlaybackLaunch(entry.item, local)
    if (saved?.appLocalMedia == true) return PlaybackLaunch(entry.item, saved)
    val parent = entry.parentItem()
    val isEpisode = entry.episode != null || entry.item.playbackEpisode != null || entry.resumeEpisodeToken != null
    val refreshed = withTimeoutOrNull(15_000) {
        attemptResume {
            when (parent.source) {
                "cloudstream" -> {
                    providers.restore()
                    val available = providers.registeredProviders()
                    val provider = available.firstOrNull { it.key == parent.syncData["providerKey"] }
                        ?: available.firstOrNull { it.name == parent.provider } ?: return@attemptResume null
                    val title = ProviderTitle(provider, parent.title, parent.url, parent.posterUrl.ifBlank { null }, parent.kind, parent.year)
                    val details = providerCatalog.details(title)
                    prepareResume(entry, details.item, isEpisode, saved, preference, filter, details.movieData,
                        refresh = { token, _, _ -> providerCatalog.sources(title, token, refresh = true) },
                    ) { token, _, _ ->
                        providerCatalog.sources(title, token)
                    }
                }
                "stremio" -> {
                    val preview = addons.bookmarkedMedia(parent) ?: return@attemptResume null
                    val (media, episodes) = addons.describe(preview)
                    val item = media.item.copy(episodes = episodes.map(AddonEpisode::toMediaEpisode))
                    prepareResume(entry, item, isEpisode, saved, preference, filter, media.id,
                        refresh = { token, ep, expired -> addons.refreshSources(media, token, ep?.season, ep?.episode, expired) },
                    ) { token, season, episode ->
                        addons.ownSources(media, token, season, episode)
                            .ifEmpty { addons.allSources(media, token, season, episode) }
                    }
                }
                else -> null
            }
        }
    }
    return refreshed ?: saved?.takeIf(StreamResult::canPlayInApp)?.let { PlaybackLaunch(entry.item, it) }
}

private suspend fun prepareResume(
    entry: HistoryItem, parent: MediaItem, isEpisode: Boolean, saved: StreamResult?,
    preference: QualityPreference, filter: QualityFilterMode, movieToken: String?,
    refresh: suspend (String, MediaEpisode?, StreamResult) -> List<StreamResult>,
    sources: suspend (String, Int?, Int?) -> List<StreamResult>,
): PlaybackLaunch? {
    val activeEpisode = if (isEpisode) entry.resumeEpisode(parent.episodes) ?: return null else null
    val token = activeEpisode?.url ?: movieToken ?: return null
    val available = sources(token, activeEpisode?.season, activeEpisode?.episode).filter(StreamResult::canPlayInApp)
    val playable = orderSources(available, preference, filter)
    val remembered = playable.indexOfFirst { it.url == saved?.url }
    val index = if (remembered >= 0) remembered else chooseStartupSource(playable)
    val stream = playable.getOrNull(index) ?: return null
    val latest = activeEpisode?.let { episodeMediaItem(parent, it) } ?: parent
    val item = latest.copy(url = entry.item.url, playbackParentUrl = entry.item.playbackParentUrl ?: latest.playbackParentUrl)
    return PlaybackLaunch(item, stream, playable, activeEpisode, refreshSources = { current, expired ->
        (current?.url ?: movieToken)?.let { refresh(it, current, expired) }.orEmpty()
    }) { next ->
        sources(next.url, next.season, next.episode).filter(StreamResult::canPlayInApp)
    }
}

private suspend fun <T> attemptResume(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
