package com.devxrohan.nuvora


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SyncedProgressShelf(rows: List<SyncProgressItem>, failed: Boolean, reload: () -> Unit, open: (SyncProgressItem) -> Unit) {
    if (rows.isEmpty() && !failed) return
    val remote = usesTelevisionLayout()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(appStringResource(R.string.app_text_continue_from_trakt), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = reload, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                ActionLabel(if (failed) appTranslatedText("Retry") else appTranslatedText("Refresh"))
            }
        }
        if (failed) Text(appStringResource(R.string.app_text_could_not_refresh_trakt_progress), Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(rows, key = SyncProgressItem::key) { entry ->
                OutlinedCard(onClick = { open(entry) }, modifier = Modifier.width(if (remote) 250.dp else 212.dp)
                    .tvFocusHighlight()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val episode = if (entry.season != null && entry.episode != null) "S${entry.season} E${entry.episode}" else "Movie"
                        Text(episode, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { entry.fraction.toFloat() }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
