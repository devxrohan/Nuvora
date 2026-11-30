package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun ExploreScreen(
    settings: SettingsState,
    catalog: TmdbService,
    searchHistory: SearchHistory,
    setLanguage: (String) -> Unit,
    openSettings: () -> Unit,
    pickMode: (ExploreMode) -> Unit,
    heroActions: HeroActions<TmdbTitle>,
    openTitle: (TmdbTitle) -> Unit,
) {
    if (!hasTmdbCatalog(settings.tmdbKey)) {
        Column(Modifier.fillMaxSize()) {
            CatalogToolbar(solid = true, title = appStringResource(R.string.nuvora_explore), actions = { ExploreCatalogSelector(ExploreMode.movies, pickMode) })
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(appStringResource(R.string.app_text_set_up_tmdb), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(appStringResource(R.string.app_text_enter_your_tmdb_api_key_to_browse_and_search_the_catalog), textAlign = TextAlign.Center)
                    FilledTonalButton(onClick = openSettings, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                        Text(appStringResource(R.string.nuvora_settings))
                    }
                }
            }
        }
        return
    }

    var genre by rememberSaveable { mutableStateOf<Int?>(null) }
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    var rating by rememberSaveable { mutableStateOf<Int?>(null) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val kind = "movie"
    val language = settings.exploreLanguage
    val filters = ExploreFilters(genre, year, rating)
    val categories = ExploreShelf.entries.filter { it != ExploreShelf.Hero }
    val apiKey = settings.tmdbKey
    var retry by remember { mutableIntStateOf(0) }
    val rows = remember(apiKey, language, kind, filters, retry) { mutableStateMapOf<ExploreShelf, Result<ExplorePage<TmdbTitle>>>() }

    val currentShelf = expanded?.let { ExploreShelf.valueOf(it) }
    if (currentShelf != null) {
        BackHandler { expanded = null }
        val initial = rows[currentShelf]?.getOrNull()
        key(currentShelf, apiKey, language, filters) {
            ExploreGrid(currentShelf.label, initial, TmdbTitle::key,
                load = { page -> currentShelf.load(catalog, apiKey, language, filters, page) },
                close = { expanded = null }) { title, _ ->
                PosterCard(title, catalog, false, Modifier.fillMaxWidth(), catalogCard = true) { openTitle(title) }
            }
        }
        return
    }

    ExploreCatalogSearch(appStringResource(R.string.nuvora_search), apiKey, searchHistory, catalog,
        tmdbKey = apiKey, itemKey = TmdbTitle::key, titleOf = { it },
        scopedProvider = SearchProviderOption("tmdb", "TMDB", null),
        supportedTypes = setOf(CatalogSearchFilter.Movies, CatalogSearchFilter.Shows, CatalogSearchFilter.Documentaries),
        search = { term, page -> catalog.search(term, apiKey, page) }, open = openTitle) { _, openSearch ->
        LaunchedEffect(apiKey, language, categories, filters, retry) {
            coroutineScope {
                categories.filter { it !in rows }.forEach { shelf ->
                    launch {
                        rows[shelf] = fetchExplorePage { shelf.load(catalog, apiKey, language, filters, 1) }
                    }
                }
            }
        }

        val state = rememberLazyListState()
        CatalogBrowseFrame(state, heroAtTop = true, actions = {
            ExploreCatalogSelector(ExploreMode.movies, pickMode) {
                ExploreFilterOptions(catalog, apiKey, kind, language, filters, setLanguage,
                    change = { next -> genre = next.genreId; year = next.year; rating = next.rating })
            }
            CatalogSearchIcon(openSearch)
        }) { topPadding ->
            LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topPadding, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = "explore-hero") {
                    TmdbExploreHero(catalog, apiKey, language, filters, heroActions)
                }
                items(categories, key = ExploreShelf::name) { shelf ->
                    val result = rows[shelf]
                    val titles = result?.getOrNull()?.titles.orEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(shelf.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (titles.isNotEmpty()) ShelfViewAll { expanded = shelf.name }
                        }
                        when {
                            result == null -> CatalogShelfPlaceholder()
                            result.isFailure -> TextButton(onClick = { retry++ }, Modifier.padding(horizontal = 16.dp)) {
                                Text(catalogErrorMessage(result.exceptionOrNull(), "Couldn't load this row.") + " Retry")
                            }
                            titles.isEmpty() -> Text(appStringResource(R.string.app_text_no_titles_found), Modifier.padding(horizontal = 16.dp))
                            else -> MediaHorizontalList(titles, TmdbTitle::key) { title ->
                                PosterCard(title, catalog, false, catalogCard = true) { openTitle(title) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TmdbExploreHero(
    catalog: TmdbService,
    apiKey: String,
    language: String,
    filters: ExploreFilters,
    actions: HeroActions<TmdbTitle>,
) {
    val state by produceState<List<Pair<TmdbTitle, CatalogHeroSlide>>?>(null, apiKey, language, filters) {
        value = null
        try {
            val loaded = ExploreShelf.Hero.load(catalog, apiKey, language, filters, 1).titles
            val featured = if (loaded.size < 3 && language != "en-US")
                ExploreShelf.Hero.load(catalog, apiKey, "en-US", ExploreFilters(), 1).titles else loaded
            val titles = featured.take(5)
            value = titles.map { it to it.heroSlide() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = emptyList()
        }
    }
    Box(Modifier.fillMaxWidth()) {
        val slides = state
        when {
            slides == null -> HomeHeroPlaceholder(usesTelevisionLayout())
            slides.isNotEmpty() -> CatalogHero(slides.map { it.second }, catalog, usesTelevisionLayout(),
                actions.forItems { index: Int -> slides[index].first })
            else -> MissingCatalogHero()
        }
    }
}

@Composable
internal fun <T> ExploreGrid(
    label: String,
    initial: ExplorePage<T>?,
    itemKey: (T) -> String,
    load: suspend (Int) -> ExplorePage<T>,
    close: (() -> Unit)?,
    searchShelf: Boolean = false,
    firstSearchFocus: androidx.compose.ui.focus.FocusRequester? = null,
    card: @Composable (T, Modifier) -> Unit,
) {
    val grid = rememberLazyGridState()
    val shelf = rememberLazyListState()
    val remote = usesTelevisionLayout()
    var titles by remember { mutableStateOf(initial?.titles.orEmpty()) }
    var nextPage by remember { mutableIntStateOf(if (initial == null) 1 else 2) }
    var more by remember { mutableStateOf(initial?.hasMore ?: true) }
    var failure by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(initial == null) }
    val nearEnd by remember(searchShelf, remote) {
        derivedStateOf {
            val last = if (searchShelf && !remote) shelf.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                else grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= titles.lastIndex - 3
        }
    }
    val currentLoad by rememberUpdatedState(load)
    LaunchedEffect(grid) {
        while (more) {
            snapshotFlow { !failure && (titles.isEmpty() || nearEnd) }.first { it }
            loading = true
            val result = fetchExplorePage { currentLoad(nextPage) }
            loading = false
            result.onSuccess { page ->
                titles = (titles + page.titles).distinctBy(itemKey)
                nextPage++
                more = page.hasMore
            }.onFailure { failure = true }
        }
    }

    if (searchShelf) {
        val firstKey = titles.firstOrNull()?.let(itemKey)
        LaunchedEffect(remote, firstKey != null, firstSearchFocus) {
            if (remote && firstKey != null && firstSearchFocus != null) {
                withFrameNanos { }
                runCatching { firstSearchFocus.requestFocus() }
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (titles.isNotEmpty()) SearchResultShelf(label, null, titles, itemKey, shelf, firstSearchFocus, tvGrid = grid, card = card)
            when {
                failure -> TextButton(onClick = { failure = false }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.app_text_couldn_t_load_titles_retry)) }
                loading -> CatalogShelfPlaceholder()
                titles.isEmpty() && !more -> Text(appStringResource(R.string.app_text_no_results), Modifier.padding(horizontal = 16.dp))
            }
        }
        return
    }
    val expanded = close != null
    val pageModifier = if (expanded) Modifier.pageEntrance(label) else Modifier
    Column(Modifier.fillMaxSize().then(pageModifier).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp, end = 8.dp)
            .heightIn(min = 50.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (close != null) IconButton(onClick = close, modifier = Modifier.tvFocusHighlight()) {
                Icon(painterResource(R.drawable.ic_action_chevron), appStringResource(R.string.app_text_close_collection))
            }
        }
        val columns = when {
            remote -> GridCells.Adaptive(televisionBrowseMetrics().posterWidth)
            expanded -> GridCells.Fixed(3)
            else -> GridCells.Adaptive(128.dp)
        }
        LazyVerticalGrid(columns, state = grid,
            contentPadding = PaddingValues(horizontal = if (expanded) 8.dp else 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (expanded) 14.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (expanded) 6.dp else 10.dp)) {
            items(titles, key = itemKey, contentType = { "poster" }) { title -> card(title, Modifier) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    failure -> TextButton(onClick = { failure = false }) { Text(appStringResource(R.string.app_text_couldn_t_load_titles_retry)) }
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    titles.isEmpty() && !more -> Text(appStringResource(R.string.app_text_no_titles_found))
                }
            }
        }
    }
}

internal suspend fun <T> fetchExplorePage(load: suspend () -> ExplorePage<T>): Result<ExplorePage<T>> = try {
    Result.success(load())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

@Composable
internal fun PosterCard(title: TmdbTitle, catalog: TmdbService, overlay: Boolean, modifier: Modifier = Modifier,
    catalogCard: Boolean = false, posterHeaders: Map<String, String> = emptyMap(), open: () -> Unit) {
    val width = if (usesTelevisionLayout()) televisionBrowseMetrics().posterWidth else 122.dp
    MultimediaCard(title.title, title.poster, catalog, overlay, modifier.width(width), catalogCard = catalogCard,
        posterHeaders = posterHeaders, open = open)
}

@Composable
internal fun TmdbArtwork(
    path: String?, wide: Boolean, catalog: TmdbService, modifier: Modifier, fit: Boolean = false,
    hero: Boolean = false, profile: Boolean = false, flat: Boolean = false, shimmer: Boolean = false,
    providerIcon: Boolean = false,
    headers: Map<String, String> = emptyMap(),
    fallback: (@Composable BoxScope.() -> Unit)? = null,
) {
    var target by remember(fit) { mutableStateOf<ArtworkTarget?>(null) }
    val outcome = key(catalog, path, wide, hero, profile, target, providerIcon, headers) {
        val loaded by produceState<Pair<Boolean, android.graphics.Bitmap?>>(false to null) {
            val size = target ?: return@produceState
            value = true to path?.let { catalog.artwork(it, wide, hero, profile, size, providerIcon, headers) }
        }
        loaded
    }
    Box(
        modifier.onSizeChanged { target = artworkTarget(it.width, it.height, fit) }
            .then(if (flat) Modifier else Modifier.clip(RoundedCornerShape(10.dp)))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        val (finished, bitmap) = outcome
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = null, Modifier.matchParentSize(),
            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
        else if (shimmer && !finished && !path.isNullOrBlank()) {
            val phase = rememberShimmerPhase()
            Box(Modifier.matchParentSize().shimmerPlaceholder(phase))
        } else if (fallback != null && (finished || path.isNullOrBlank())) {
            fallback()
        } else if (!hero && !fit && (finished || path.isNullOrBlank())) ThumbnailPlaceholder(Modifier.align(Alignment.Center))
    }
}
