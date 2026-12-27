package com.devxrohan.nuvora


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerEpisodesTab(
    episodes: List<MediaEpisode>,
    currentEpisode: MediaEpisode?,
    item: MediaItem,
    artwork: TmdbService,
    progressFor: (MediaEpisode) -> EpisodeWatchState,
    focusCurrent: Boolean,
    catalogSettings: SettingsState,
    currentDurationMs: Long = 0L,
    onPick: (MediaEpisode, List<MediaEpisode>) -> Unit,
) {
    if (episodes.isEmpty()) {
        Text(appStringResource(R.string.app_text_no_episodes), modifier = Modifier.padding(12.dp))
        return
    }

    val remote = usesTelevisionLayout()
    val localSeasons = remember(episodes) { episodes.map { it.season }.distinct().sorted() }
    val catalogTitle = remember(item.parentPlaybackUrl, item.tmdbId) {
        item.toTmdbTitle()?.takeIf { !it.anilist && (item.source == "tmdb" ||
            item.source == "stremio" || item.syncData["nuvoraDiscovery"] in setOf("nuvio", "stremio")) }
    }
    val episodeApiKey = if (item.syncData["nuvoraDiscovery"] == "nuvio")
        catalogSettings.nuvioTmdbKey.ifBlank { catalogSettings.tmdbKey } else catalogSettings.tmdbKey
    val seasonMetadata by produceState(emptyList<TmdbSeason>(), catalogTitle?.key, episodeApiKey, catalogSettings.exploreLanguage) {
        if (catalogTitle != null) value = tmdbLookup {
            artwork.seasons(catalogTitle, episodeApiKey, catalogSettings.exploreLanguage)
        }.orEmpty()
    }
    val seasons = (localSeasons + seasonMetadata.map { it.number }).distinct().sorted()
    var season by remember(currentEpisode?.season, item.url) {
        mutableStateOf(currentEpisode?.season?.takeIf { it in seasons } ?: seasons.firstOrNull())
    }
    var pickedSeason by remember(item.url) { mutableStateOf(false) }
    val selectedSeason = season
    val local = remember(episodes, selectedSeason) { episodes.filter { it.season == selectedSeason } }
    val combinedCatalog = item.syncData["catalogLinkPage"] == "true" && item.source == "tmdb"
    val needsCatalog = (local.isEmpty() || local.any { it.runtime == null } || combinedCatalog && local.size == 1) &&
        catalogTitle != null && selectedSeason != null
    val remoteEpisodes by key(catalogTitle?.key, selectedSeason) {
        produceState<List<MediaEpisode>?>(null, needsCatalog, episodeApiKey, catalogSettings.exploreLanguage) {
            if (catalogTitle != null && selectedSeason != null && needsCatalog) {
                val label = seasonMetadata.firstOrNull { it.number == selectedSeason } ?: TmdbSeason(selectedSeason, "Season $selectedSeason")
                value = tmdbLookup { artwork.episodes(catalogTitle, selectedSeason, episodeApiKey, catalogSettings.exploreLanguage) }
                    .orEmpty().map { catalogSourceEpisode(label, it).copy(url = "${label.number}:${it.number}") }
            }
        }
    }
    val metadata = remember(remoteEpisodes) { remoteEpisodes.orEmpty().associateBy { it.season to it.episode } }
    val displayed = if (combinedCatalog && remoteEpisodes.orEmpty().size > local.size) remoteEpisodes.orEmpty()
        else local.ifEmpty { remoteEpisodes.orEmpty() }
    val anchor = remember(displayed, currentEpisode) {
        if (currentEpisode == null) 0 else displayed.indexOfFirst { it.url == currentEpisode.url ||
            it.season == currentEpisode.season && it.episode > 0 && it.episode == currentEpisode.episode }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = anchor)
    val focus = remember { FocusRequester() }
    val shape = RoundedCornerShape(8.dp)
    Column {
        if (seasons.size > 1) {
            val seasonIndex = seasons.indexOf(selectedSeason).coerceAtLeast(0)
            val seasonState = rememberLazyListState(initialFirstVisibleItemIndex = seasonIndex)
            LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), state = seasonState,
                contentPadding = PaddingValues(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasons, key = { it }, contentType = { "season" }) { number ->
                    FilterChip(
                        selected = number == selectedSeason,
                        onClick = { pickedSeason = true; season = number },
                        label = { ActionLabel(if (number > 0) appStringResource(R.string.ui_season_number, number) else appStringResource(R.string.ui_extra_special_episodes)) },
                        modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 8.dp),
                    )
                }
            }
        }
        if (local.isEmpty() && needsCatalog && remoteEpisodes == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (displayed.isEmpty()) Text(appTranslatedText("No episodes available for this season."), Modifier.padding(12.dp))
        LaunchedEffect(season, displayed.size) { if (displayed.isNotEmpty()) listState.scrollToItem(anchor) }
        LazyColumn(
        modifier = Modifier.weight(1f),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        itemsIndexed(displayed, key = { index, episode -> "$index:${episode.url}" }) { index, episode ->
            val active = currentEpisode != null && (episode.url == currentEpisode.url ||
                episode.season == currentEpisode.season && episode.episode == currentEpisode.episode && episode.episode > 0)
            val progress = remember(episode, progressFor) { progressFor(episode) }
            val fraction = progress.fraction
            val watched = progress.watched
            var focused by remember { mutableStateOf(false) }
            val autoFocus = remote && focusCurrent && !pickedSeason && index == anchor
            if (autoFocus) LaunchedEffect(focus) {
                withFrameNanos { }
                focus.requestFocus()
            }
            val number = when {
                episode.season > 0 -> "S${episode.season} E${episode.episode}"
                episode.episode > 0 -> "E${episode.episode}"
                else -> ""
            }
            val name = listOf(number, episode.name.trim()).filter(String::isNotEmpty).joinToString(" · ").ifEmpty { "Episode" }
            val runtime = episode.runtime?.takeIf { it > 0 } ?: metadata[episode.season to episode.episode]?.runtime
                ?: (if (active && currentDurationMs > 0L) currentDurationMs else progress.durationMs)
                    .takeIf { it > 0L }?.let { ((it + 30_000L) / 60_000L).toInt().coerceAtLeast(1) }
            val details = listOfNotNull(
                runtime?.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "$it min" },
                when (episode.dubStatus) {
                    DubStatus.dubbed -> "DUB"
                    DubStatus.subbed -> "SUB"
                    DubStatus.none -> null
                },
                "Watched".takeIf { watched },
            ).joinToString(" · ")
            ListItem(
                headlineContent = {
                    Text(name, color = Color.White, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = if (details.isEmpty()) null else ({
                    Text(details, color = Color.White.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }),
                leadingContent = {
                    EpisodeStill(episode, item, artwork, active, watched, fraction)
                },
                trailingContent = if (!active) null else ({
                    Text(appStringResource(R.string.app_text_playing), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                }),
                colors = ListItemDefaults.colors(
                    containerColor = if (active || focused) Color.White.copy(alpha = 0.12f) else Color.Transparent,
                ),
                modifier = Modifier.clip(shape)
                    .then(if (autoFocus) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged { focused = remote && it.isFocused }
                    .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                    .clickable { onPick(episode, displayed) },
            )
        }
    }
    }
}

@Composable
private fun EpisodeStill(
    episode: MediaEpisode,
    item: MediaItem,
    artwork: TmdbService,
    active: Boolean,
    watched: Boolean,
    fraction: Float,
) {
    Box(Modifier.width(96.dp).aspectRatio(BackdropAspectRatio).clip(RoundedCornerShape(6.dp))) {
        val fallback = item.bannerUrl?.takeIf(String::isNotBlank) ?: item.posterUrl.takeIf(String::isNotBlank)
        val poster = episode.posterUrl?.takeIf(String::isNotBlank)
        TmdbArtwork(poster ?: fallback, true, artwork, Modifier.matchParentSize(),
            headers = if (poster == null) item.headers else episode.headers.ifEmpty { item.headers },
            fallback = fallback?.takeIf { poster != null && poster != it }?.let { image ->
                { TmdbArtwork(image, true, artwork, Modifier.matchParentSize(), headers = item.headers) }
            })
        if (active || watched) Box(
            Modifier.matchParentSize().background(Color.Black.copy(alpha = if (active) 0.4f else 0.28f)),
            contentAlignment = Alignment.Center,
        ) {
            if (active) Text("▶", color = Color.White, style = MaterialTheme.typography.titleLarge)
        }
        if (fraction > 0f) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
            )
        }
    }
}
