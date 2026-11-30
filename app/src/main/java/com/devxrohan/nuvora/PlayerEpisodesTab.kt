package com.devxrohan.nuvora


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
    onPick: (MediaEpisode) -> Unit,
) {
    if (episodes.isEmpty()) {
        Text(appStringResource(R.string.app_text_no_episodes), modifier = Modifier.padding(12.dp))
        return
    }

    val remote = usesTelevisionLayout()
    val anchor = remember(episodes) { episodes.indexOf(currentEpisode).coerceAtLeast(0) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = anchor)
    val focus = remember { FocusRequester() }
    val shape = RoundedCornerShape(8.dp)
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        itemsIndexed(episodes, key = { index, episode -> "$index:${episode.url}" }) { index, episode ->
            val active = episode == currentEpisode
            val progress = remember(episode, progressFor) { progressFor(episode) }
            val fraction = progress.fraction
            val watched = progress.watched
            var focused by remember { mutableStateOf(false) }
            val autoFocus = remote && focusCurrent && index == anchor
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
            val details = listOfNotNull(
                episode.airDate?.takeIf(String::isNotBlank),
                episode.runtime?.takeIf { it > 0 }?.let { "$it min" },
                when (episode.dubStatus) {
                    DubStatus.dubbed -> "DUB"
                    DubStatus.subbed -> "SUB"
                    DubStatus.none -> null
                },
                "Watched".takeIf { watched },
            ).joinToString(" · ")
            ListItem(
                headlineContent = {
                    Text(name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                    .clickable { onPick(episode) },
            )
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
