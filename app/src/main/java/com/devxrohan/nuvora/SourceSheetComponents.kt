package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun List<StreamResult>.filterSourceRows(query: String, hdOnly: Boolean): List<StreamResult> {
    val term = foldForSearch(query.trim())
    if (term.isBlank() && !hdOnly) return this
    val hdQualities = setOf("1080p", "2K", "4K")
    return filter { stream ->
        (!hdOnly || qualityBadge(stream) in hdQualities) &&
            (term.isBlank() || term in foldForSearch(stream.displaySource))
    }
}

@Composable
internal fun SourceSheetFilters(query: String, onQueryChange: (String) -> Unit, hdOnly: Boolean, toggleHd: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(query, onQueryChange, Modifier.fillMaxWidth().remoteTextField(),
            label = { Text(appStringResource(R.string.app_text_filter_sources)) }, singleLine = true)
        CatalogChoiceChip(hdOnly, toggleHd, label = { ActionLabel(appStringResource(R.string.app_text_1080p_and_above)) })
    }
}

@Composable
internal fun SourceSheetRow(stream: StreamResult, play: () -> Unit, download: () -> Unit) {
    val label = remember(stream) { playerSourceLabel(stream) }
    val canDownload = !usesTelevisionLayout()
    val downloadSupported = canDownload && remember(stream) { runCatching { downloadAddress(stream) }.isSuccess }
    ListItem(
        headlineContent = { Text(label.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                label.quality?.let { SourceTag(it) }
                label.size?.let { SourceTag(it) }
            }
        },
        trailingContent = {
            Row {
                TextButton(onClick = play, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.ui_home_play)) }
                if (canDownload) TextButton(onClick = download, enabled = downloadSupported, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                    ActionLabel(appStringResource(R.string.setup_download))
                }
            }
        },
    )
}

@Composable
private fun SourceTag(text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraSmall, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
        Text(text, Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}
