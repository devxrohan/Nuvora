package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

@Composable
internal fun ShelfScrollControls(state: LazyListState) {
    if (usesTelevisionLayout() || LocalConfiguration.current.screenWidthDp < tabletLayoutWidth.value) return
    val canGoBack by remember(state) { derivedStateOf { state.canScrollBackward } }
    val canGoForward by remember(state) { derivedStateOf { state.canScrollForward } }
    if (!canGoBack && !canGoForward) return
    val scope = rememberCoroutineScope()
    fun move(direction: Int) {
        if (direction < 0 && !state.canScrollBackward || direction > 0 && !state.canScrollForward) return
        val info = state.layoutInfo
        val page = info.visibleItemsInfo.count { item ->
            item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset
        }
        if (info.totalItemsCount <= 1) return
        val target = shelfScrollTarget(state.firstVisibleItemIndex, page, info.totalItemsCount, direction)
        scope.launch { state.animateScrollToItem(target) }
    }
    Row {
        ShelfStep("‹", "Previous titles") { move(-1) }
        ShelfStep("›", "Next titles") { move(1) }
    }
}

@Composable
private fun ShelfStep(glyph: String, label: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp).semantics {
        contentDescription = label
    }) { Text(glyph) }
}

internal fun shelfScrollTarget(first: Int, visible: Int, count: Int, direction: Int): Int =
    (first + visible.coerceAtLeast(1) * direction).coerceIn(0, (count - 1).coerceAtLeast(0))
