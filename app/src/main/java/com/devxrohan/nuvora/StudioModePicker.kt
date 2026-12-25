package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.getValue
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioModes(mode: StudioMode, enabled: Boolean, select: (StudioMode) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 560.dp) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            StudioMode.entries.chunked(columns).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { option ->
                        val selected = mode == option
                        val radius by animateDpAsState(if (selected) 21.dp else 13.dp, label = "mode shape")
                        val shape = RoundedCornerShape(radius)
                        val color by animateColorAsState(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer, label = "studio mode")
                        Surface(onClick = { select(option) }, enabled = enabled, shape = shape, color = color,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFocusHighlight(shape)) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(appTranslatedText(option.label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
            Crossfade(mode, label = "mode description") { current ->
                Text(appTranslatedText(current.description), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun StudioGenres(genre: StudioGenre, select: (StudioGenre) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 3.dp)) {
        items(StudioGenre.entries, key = StudioGenre::name, contentType = { "studio-genre" }) { option ->
            FilterChip(genre == option, { select(option) }, label = { ActionLabel(appTranslatedText(option.label)) },
                modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 6.dp))
        }
    }
}
