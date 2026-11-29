package com.devxrohan.nuvora

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun <T> MediaHorizontalList(
    titles: List<T>,
    keyOf: (T) -> String,
    inset: Boolean = true,
    card: @Composable (T) -> Unit,
) {
    val layout = Modifier.fillMaxWidth()
    LazyRow(
        modifier = if (usesTelevisionLayout()) layout.focusGroup() else layout,
        contentPadding = PaddingValues(horizontal = if (inset) 16.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(titles, key = keyOf, contentType = { "media-card" }) { title -> card(title) }
    }
}
