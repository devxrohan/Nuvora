package com.devxrohan.nuvora



import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp

@Composable
internal fun WatchlistScreen(
    items: List<MediaItem>,
    catalog: TmdbService,
    detailsVisible: Boolean,
    openStudio: () -> Unit,
    open: (MediaItem) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val remote = usesTelevisionLayout()
    val minCardWidth = (if (remote) televisionBrowseMetrics().posterWidth * .9f else 96.dp) * LocalHomeCards.current.sizeMultiplier
    var returnTarget by rememberSaveable { mutableStateOf<String?>(null) }

    var filter by rememberSaveable { mutableStateOf(CatalogSearchFilter.All) }
    var pickFilter by rememberSaveable { mutableStateOf(false) }
    var scrollingForward by remember(filter) { mutableStateOf(false) }
    val fabScroll = rememberScrollDirection(filter) { scrollingForward = it }
    val showStudio by remember(remote, grid) { derivedStateOf { remote || !scrollingForward || !grid.canScrollBackward } }
    val categories = CatalogSearchFilter.entries.visibleCatalogTitles()
    val visible = remember(items, filter) {
        if (filter == CatalogSearchFilter.All) items
        else items.filter { CatalogSearchFilter.watchlistCategory(it) == filter }
    }
    Box(Modifier.fillMaxSize().nestedScroll(fabScroll)) {
        Column(Modifier.fillMaxSize()) {
            if (remote) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvPlayerAction(R.drawable.ic_action_filter, filter.displayLabel()) { pickFilter = true }
                Text(appPluralStringResource(R.plurals.ui_title_count, visible.size, visible.size),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, key = { it.name }) { kind ->
                    CatalogChoiceChip(filter == kind, { filter = kind }, label = { ActionLabel(kind.displayLabel()) })
                }
            }

            if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(appStringResource(if (filter == CatalogSearchFilter.All) R.string.ui_app_watchlist_empty else R.string.ui_app_watchlist_empty_filter), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        if (filter == CatalogSearchFilter.All) Text(appStringResource(R.string.app_text_add_a_title_to_find_it_here), textAlign = TextAlign.Center)
                    }
                }
            } else {

                LazyVerticalGrid(
                    modifier = if (remote) Modifier.focusRestorer() else Modifier,
                    columns = GridCells.Adaptive(minSize = minCardWidth),
                    state = grid,
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = maxOf(86.dp, navigationEndPadding(16.dp))),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visible, key = MediaItem::url) { saved ->
                        val title = saved.toTmdbTitle() ?: TmdbTitle(
                            0, saved.kind.name, saved.title, saved.posterUrl.takeIf(String::isNotBlank),
                            saved.bannerUrl, saved.year?.toString().orEmpty(), saved.description.orEmpty(),
                        )
                        val restore = remote && !detailsVisible && returnTarget == saved.url
                        val card = Modifier.fillMaxWidth().then(if (restore) Modifier.focusRequester(focus) else Modifier)
                        MultimediaCard(title.title, title.poster, catalog, overlay = false, modifier = card, catalogCard = true,
                            posterHeaders = saved.headers.takeIf { saved.source == "cloudstream" }.orEmpty(),
                            backdrop = title.backdrop, quality = saved.syncData["catalogQuality"] ?: title.quality) {
                            if (remote) returnTarget = saved.url
                            open(saved)
                        }
                        if (restore) LaunchedEffect(saved.url) {
                            withFrameNanos { }
                            focus.requestFocus()
                            returnTarget = null
                        }
                    }
                }
                LaunchedEffect(detailsVisible, returnTarget, visible) {
                    if (!remote || detailsVisible) return@LaunchedEffect
                    val target = returnTarget ?: return@LaunchedEffect
                    val index = visible.indexOfFirst { it.url == target }
                    if (index == -1) returnTarget = null
                    else if (grid.layoutInfo.visibleItemsInfo.none { it.key == target }) grid.scrollToItem(index)
                }
            }
        }
        val shape = RoundedCornerShape(16.dp)
        AnimatedVisibility(showStudio, Modifier.align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = navigationEndPadding(16.dp)), enter = fadeIn(), exit = fadeOut()) {
        FloatingActionButton(onClick = openStudio, shape = shape,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.tvFocusHighlight(shape)) {
            Icon(painterResource(R.drawable.ic_ai_studio), appTranslatedText("AI Studio"), Modifier.size(24.dp))
        }
        }
    }
    if (pickFilter && remote) ChoiceDialog(appStringResource(R.string.app_text_watchlist_category),
        categories.map { it.name to it.displayLabel() }, filter.name, { pickFilter = false }) {
        filter = CatalogSearchFilter.valueOf(it)
    }

}
