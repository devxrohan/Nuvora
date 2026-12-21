package com.devxrohan.nuvora


import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerTorrentFilesTab(
    playback: TorrentPlaybackInfo,
    status: TorrentStatus?,
    onPick: (TorrentMediaFile) -> Unit,
) {
    val television = usesTelevisionLayout()
    val metrics = PlayerPanelMetrics.forTelevision(television)
    val selected = playback.selected.index
    val initial = playback.files.indexOfFirst { it.index == selected }.coerceAtLeast(0) + 1
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initial)
    val focus = remember { FocusRequester() }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "torrent-status") {
            val rate = status?.let { formatFileSize(it.downloadSpeed.toLong(), 1) + "/s · " + it.seeds + " seeds · " + it.peers + " peers" }
            Text(rate ?: "Torrent files", color = metrics.secondaryText, fontSize = metrics.detailSize)
        }
        items(playback.files, key = { it.index }) { file ->
            val active = file.index == selected
            val requestFocus = television && active
            if (requestFocus) LaunchedEffect(focus) { focus.requestFocus() }
            ListItem(
                headlineContent = {
                    Text(file.name, color = Color.White, fontSize = metrics.labelSize, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                },
                supportingContent = file.sizeBytes?.let { bytes ->
                    { Text(formatFileSize(bytes), color = metrics.secondaryText, fontSize = metrics.detailSize) }
                },
                trailingContent = if (active) {
                    { Text(appStringResource(R.string.app_text_playing), color = metrics.secondaryText, fontSize = metrics.detailSize) }
                } else null,
                colors = ListItemDefaults.colors(containerColor = if (active) Color.White.copy(alpha = 0.12f) else Color.Transparent),
                modifier = Modifier.fillMaxWidth().then(if (requestFocus) Modifier.focusRequester(focus) else Modifier)
                    .tvFocusHighlight(androidx.compose.material3.MaterialTheme.shapes.small).clickable { onPick(file) },
            )
        }
    }
}
