package com.devxrohan.nuvora

import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

@Composable
internal fun EpisodeWatchAction(history: HistoryRepository, item: MediaItem, episode: MediaEpisode? = null) {
    val revision by history.episodeWatchUpdates.collectAsState()
    val watched = remember(history, revision, item, episode) { history.episodeWatchState(item, episode).watched }
    TextButton(onClick = { history.setEpisodeWatched(item, episode, watched = !watched) }) {
        ActionLabel(if (watched) appTranslatedText("Mark unwatched") else appTranslatedText("Mark watched"))
    }
}
