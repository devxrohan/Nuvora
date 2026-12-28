package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed as rowItemsIndexed
import kotlinx.coroutines.flow.collect
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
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
    mode: ExploreMode = ExploreMode.movies,
    catalogName: String? = null,
    extraCatalogRow: (@Composable (String, Int) -> Unit)? = null,
    additionalHomeRows: Set<String> = emptySet(),
    openTitle: (TmdbTitle) -> Unit,
) {
    val continueWatching = LocalCatalogContinueWatching.current
    if (!hasTmdbCatalog(settings.tmdbKey)) {
        Column(Modifier.fillMaxSize()) {
            CatalogToolbar(solid = true, title = when (BuildConfig.CATALOG_PREVIEW) {
                "" -> appStringResource(R.string.nuvora_explore)
                "picker" -> null
                else -> "Home"
            }, actions = { ExploreCatalogSelector(mode, pickMode, catalogName) })
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(appStringResource(R.string.app_text_set_up_tmdb), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(appStringResource(R.string.app_text_enter_your_tmdb_api_key_to_browse_and_search_the_catalog), textAlign = TextAlign.Center)
                    FilledTonalButton(onClick = openSettings, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                        ActionLabel(appStringResource(R.string.nuvora_settings))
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
    val rowPrefix = if (mode == ExploreMode.nuvio) "nuvio:" else ""
    val categories = ExploreShelf.entries.filterNot { it == ExploreShelf.Hero || "$rowPrefix${it.name}" in settings.hiddenHomeRows }
        .sortedBy { settings.homeRowOrder.searchOrder("$rowPrefix${it.name}") }
    val apiKey = settings.tmdbKey
    var retry by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var handledRefresh by remember { mutableIntStateOf(0) }
    val rows = remember(apiKey, language, filters, retry) {
        mutableStateMapOf<ExploreShelf, Result<ExplorePage<TmdbTitle>>>().apply {
            if (BuildConfig.CATALOG_PREVIEW == "picker" && retry == 0) {
                categories.forEach { shelf ->
                    catalog.cachedHomePage(shelf, apiKey, language, filters)?.let { put(shelf, Result.success(it)) }
                }
            }
        }
    }

    val currentShelf = expanded?.let { ExploreShelf.valueOf(it) }
    if (currentShelf != null) {
        BackHandler { expanded = null }
        val initial = rows[currentShelf]?.getOrNull()
        key(currentShelf, apiKey, language, filters) {
            ExploreGrid(currentShelf.label, initial, TmdbTitle::key,
                load = { page -> currentShelf.load(catalog, apiKey, language, filters, page) },
                close = { expanded = null }) { title, focus ->
                PosterCard(title, catalog, false, focus.fillMaxWidth(), catalogCard = true) { openTitle(title) }
            }
        }
        return
    }

    ExploreCatalogSearch(appStringResource(R.string.nuvora_search), apiKey, searchHistory, catalog,
        tmdbKey = apiKey, itemKey = TmdbTitle::key, titleOf = { it },
        scopedProvider = if (mode == ExploreMode.nuvio) SearchProviderOption("catalog:nuvio", "Nuvio", NUVIO_SEARCH_ICON)
            else SearchProviderOption("tmdb", "TMDB", null),
        supportedTypes = setOf(CatalogSearchFilter.Movies, CatalogSearchFilter.Shows, CatalogSearchFilter.Documentaries),
        search = { term, page -> catalog.search(term, apiKey, page) }, open = openTitle) { _, openSearch ->
        LaunchedEffect(apiKey, language, categories, filters, retry, refresh) {
            val force = refresh != handledRefresh
            refreshing = force
            try {
                coroutineScope {
                    categories.filter { force || it !in rows }.forEach { shelf ->
                        launch {
                            val result = fetchExplorePage { catalog.homePage(shelf, apiKey, language, filters, refresh = force) }
                            if (result.isSuccess || shelf !in rows) rows[shelf] = result
                        }
                    }
                }
                handledRefresh = refresh
            } finally {
                refreshing = false
            }
        }

        val state = rememberLazyListState()
        CatalogBrowseFrame(state, heroAtTop = true, refreshing = refreshing, refresh = { refresh++ }, actions = {
            ExploreCatalogSelector(mode, pickMode, catalogName) {
                ExploreFilterOptions(catalog, apiKey, kind, language, filters, setLanguage,
                    change = { next -> genre = next.genreId; year = next.year; rating = next.rating },
                    showCatalogChoices = mode == ExploreMode.movies)
            }
            if (!LocalCatalogOnlyHome.current) CatalogSearchIcon(openSearch)
        }) { topPadding ->
            LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topPadding, bottom = navigationEndPadding(24.dp)),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "explore-hero") {
                    TmdbExploreHero(catalog, apiKey, language, filters, heroActions, refresh)
                }
                if (continueWatching != null) item(key = "continue-watching") { continueWatching() }
                if (mode == ExploreMode.movies && settings.personalizedHome) item(key = "for-you") {
                    HomeCardRow("home:for-you", "catalog") { PersonalizedShelf(catalog, openTitle) }
                }
                val builtIn = categories.associateBy { "$rowPrefix${it.name}" }
                val extra = if (mode == ExploreMode.movies && extraCatalogRow != null)
                    additionalHomeRows
                else emptySet()
                val rowKeys = (settings.homeRowOrder + extra + builtIn.keys).distinct().filter { it in extra || it in builtIn }
                items(rowKeys, key = { it }) { rowKey ->
                    val shelf = builtIn[rowKey]
                    if (shelf == null) {
                        extraCatalogRow?.invoke(rowKey, refresh)
                        return@items
                    }
                    val service = if (mode == ExploreMode.nuvio) "nuvio" else "catalog"
                    HomeCardRow(rowKey, service) {
                        TmdbHomeShelf(shelf, rows[shelf], catalog, openTitle, { retry++ }) { expanded = shelf.name }
                    }
                }
            }
        }
    }
}

@Composable
private fun TmdbHomeShelf(
    shelf: ExploreShelf, result: Result<ExplorePage<TmdbTitle>>?, catalog: TmdbService,
    openTitle: (TmdbTitle) -> Unit, retry: () -> Unit, expand: () -> Unit,
) {
    val titles = result?.getOrNull()?.titles.orEmpty().visibleCatalogTitles()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(appTranslatedText(shelf.label), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (titles.isNotEmpty()) ShelfViewAll { expand() }
        }
        when {
            result == null -> CatalogShelfPlaceholder()
            result.isFailure -> TextButton(onClick = { retry() }, Modifier.padding(horizontal = 16.dp)) {
                ActionLabel(catalogErrorMessage(result.exceptionOrNull(), "Couldn't load this row.") + " Retry")
            }
            titles.isEmpty() -> Text(appStringResource(R.string.app_text_no_titles_found), Modifier.padding(horizontal = 16.dp))
            else -> MediaHorizontalList(titles, TmdbTitle::key) { title ->
                PosterCard(title, catalog, false, catalogCard = true) { openTitle(title) }
            }
        }
    }
}

@Composable
internal fun ExtraTmdbShelf(
    shelf: ExploreShelf, catalog: TmdbService, settings: SettingsState, refresh: Int,
    open: (TmdbTitle) -> Unit, expand: () -> Unit,
) {
    val apiKey = settings.tmdbKey
    val language = settings.exploreLanguage
    val filters = ExploreFilters()
    var retry by remember { mutableIntStateOf(0) }
    val result by produceState<Result<ExplorePage<TmdbTitle>>?>(null, shelf, apiKey, language, refresh, retry) {
        if (!hasTmdbCatalog(apiKey)) return@produceState
        value = try {
            Result.success(shelf.load(catalog, apiKey, language, filters, 1, refresh = refresh > 0 || retry > 0))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    if (hasTmdbCatalog(apiKey)) TmdbHomeShelf(shelf, result, catalog, open, { retry++ }, expand)
}

@Composable
private fun TmdbExploreHero(
    catalog: TmdbService,
    apiKey: String,
    language: String,
    filters: ExploreFilters,
    actions: HeroActions<TmdbTitle>,
    refresh: Int,
) {
    val initialSlides = remember(apiKey, language, filters) {
        catalog.cachedHomePage(ExploreShelf.Hero, apiKey, language, filters)?.titles?.takeIf {
            it.size >= 3 || language == "en-US"
        }?.take(5)?.map { it to it.heroSlide() }
    }
    val state by produceState<List<Pair<TmdbTitle, CatalogHeroSlide>>?>(initialSlides, apiKey, language, filters, refresh) {
        if (refresh == 0) {
            value = initialSlides
            if (initialSlides != null) return@produceState
        }
        try {
            val loaded = catalog.homePage(ExploreShelf.Hero, apiKey, language, filters, refresh = refresh != 0).titles
            val featured = if (loaded.size < 3 && language != "en-US")
                catalog.homePage(ExploreShelf.Hero, apiKey, "en-US", ExploreFilters(), refresh = refresh != 0).titles else loaded
            val titles = featured.take(5)
            value = titles.map { it to it.heroSlide() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (value == null) value = emptyList()
        }
    }
    Box(Modifier.fillMaxWidth()) {
        val slides = state?.visibleCatalogTitles()
        when {
            slides == null -> HomeHeroPlaceholder(usesTelevisionLayout())
            slides.isNotEmpty() -> CatalogHero(slides.map { it.second }, catalog, usesTelevisionLayout(),
                actions.forItems { index: Int -> slides[index].first },
                enrich = { index ->
                    val title = slides[index].first
                    val details = catalog.detailsForEpisodes(title, apiKey, language)
                    val item = details.presentationItem()
                    val imdb = catalog.imdbRating(item)
                    slides[index].second.copy(metadata = mediaPresentationLabels(item, imdb))
                })
            else -> MissingCatalogHero()
        }
    }
}

internal val LocalTvExpandedCollection = compositionLocalOf<((Boolean) -> Unit)?> { null }

@Composable
internal fun <T> ExploreGrid(
    label: String,
    initial: ExplorePage<T>?,
    itemKey: (T) -> String,
    load: suspend (Int) -> ExplorePage<T>,
    close: (() -> Unit)?,
    firstSearchFocus: FocusRequester? = null,
    searchCategory: ((T) -> CatalogSearchFilter)? = null,
    card: @Composable (T, Modifier) -> Unit,
) {
    val grid = rememberLazyGridState()
    val remote = usesTelevisionLayout()
    val searchResults = firstSearchFocus != null
    var titles by remember { mutableStateOf(initial?.titles.orEmpty()) }
    var nextPage by remember { mutableIntStateOf(if (initial == null) 1 else 2) }
    var more by remember { mutableStateOf(initial?.hasMore ?: true) }
    var failure by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(initial == null) }
    val hideExplicit = filterExplicitContentEnabled()
    val visibleTitles by remember(hideExplicit) {
        derivedStateOf { if (hideExplicit) titles.filterNot(::hasExplicitCatalogContent) else titles }
    }
    val categories = remember(visibleTitles, searchCategory) {
        searchCategory?.let { category -> visibleTitles.groupBy(category).toSortedMap(compareBy { it.ordinal }) }
    }
    var loadNextSearchPage by remember { mutableStateOf(false) }
    val nearEnd by remember(grid, hideExplicit) {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= visibleTitles.lastIndex - 3
        }
    }
    val currentLoad by rememberUpdatedState(load)
    LaunchedEffect(grid, hideExplicit) {
        while (more) {
            snapshotFlow {
                val moreRequested = if (searchCategory == null) nearEnd else loadNextSearchPage
                !failure && (visibleTitles.isEmpty() || moreRequested)
            }.first { it }
            loadNextSearchPage = false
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

    val hasResults = visibleTitles.isNotEmpty()
    val expanded = close != null
    val gridEntry = remember { FocusRequester() }
    val firstFocus = firstSearchFocus ?: gridEntry.takeIf { remote && expanded }
    LaunchedEffect(remote, hasResults, firstFocus) {
        if (remote && hasResults && firstFocus != null) {
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }
    val expandedState = LocalTvExpandedCollection.current
    if (remote && expanded && !searchResults && expandedState != null) {
        DisposableEffect(expandedState) {
            expandedState(true)
            onDispose { expandedState(false) }
        }
    }
    val pageModifier = if (expanded) Modifier.pageEntrance(label) else Modifier
    Column(Modifier.fillMaxSize().then(pageModifier)
        .then(if (searchResults || remote && expanded) Modifier else Modifier.browsingStatusBarPadding())) {
        if (!searchResults) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp, end = 8.dp)
            .heightIn(min = 50.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (close != null) IconButton(onClick = close, modifier = Modifier.tvIconFocus()) {
                Icon(painterResource(R.drawable.ic_action_chevron), appStringResource(R.string.app_text_close_collection))
            }
        }
        val categorizedSearch = searchResults && searchCategory != null
        val columns = when {
            categorizedSearch -> GridCells.Fixed(1)
            remote -> GridCells.Adaptive(televisionBrowseMetrics().posterWidth)
            expanded -> GridCells.Fixed(3)
            searchResults -> GridCells.Adaptive(120.dp)
            else -> GridCells.Adaptive(128.dp)
        }
        val inset = when {
            categorizedSearch -> 0.dp
            expanded -> 8.dp
            else -> 16.dp
        }
        LazyVerticalGrid(columns, state = grid,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .then(if (remote && searchResults) Modifier.focusRestorer() else Modifier),
            contentPadding = PaddingValues(start = inset, end = inset,
                top = 8.dp, bottom = navigationEndPadding(8.dp)),
            verticalArrangement = Arrangement.spacedBy(if (expanded) 14.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (expanded || categorizedSearch) 6.dp else 10.dp)) {
            if (categories == null) {
                itemsIndexed(visibleTitles, key = { _, title -> itemKey(title) }, contentType = { _, _ -> "poster" }) { index, title ->
                    val focus = if (index == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier
                    card(title, focus)
                }
            } else {
                val firstCategory = categories.keys.firstOrNull()
                categories.forEach { (category, entries) ->
                    item(key = "search-category:" + category.name, contentType = "search-category") {
                        CatalogSearchResultRow(category, entries, itemKey,
                            firstFocus.takeIf { category == firstCategory },
                            requestMore = if (more && !loading && !failure) ({ loadNextSearchPage = true }) else null,
                            card = card)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    failure -> TextButton(onClick = {
                        failure = false
                        loadNextSearchPage = true
                    }, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                        ActionLabel(appStringResource(R.string.app_text_couldn_t_load_titles_retry))
                    }
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    categorizedSearch && more -> TextButton(onClick = { loadNextSearchPage = true },
                        modifier = Modifier.padding(horizontal = 16.dp).tvFocusHighlight(verticalInset = 4.dp)) {
                        ActionLabel(appStringResource(R.string.catalog_search_more))
                    }
                    !hasResults && !more -> Text(appStringResource(if (searchResults) R.string.app_text_no_results else R.string.app_text_no_titles_found))
                }
            }
        }
    }
}

@Composable
private fun <T> CatalogSearchResultRow(
    category: CatalogSearchFilter, entries: List<T>, itemKey: (T) -> String, firstFocus: FocusRequester?,
    requestMore: (() -> Unit)?, card: @Composable (T, Modifier) -> Unit,
) {
    val remote = usesTelevisionLayout()
    val row = rememberLazyListState()
    val width = if (remote) televisionBrowseMetrics().posterWidth else 142.dp
    val loadMore by rememberUpdatedState(requestMore)
    LaunchedEffect(row, entries.size) {
        snapshotFlow {
            row.canScrollBackward && (row.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= entries.lastIndex - 2
        }.collect { nearEnd -> if (nearEnd) loadMore?.invoke() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(category.displayLabel(), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        LazyRow(Modifier.fillMaxWidth().then(if (remote) Modifier.focusGroup() else Modifier), state = row,
            contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rowItemsIndexed(entries, key = { _, item -> itemKey(item) }, contentType = { _, _ -> "poster" }) { index, title ->
                val focus = if (index == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier
                card(title, Modifier.width(width).then(focus))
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
    catalogCard: Boolean = false, posterHeaders: Map<String, String> = emptyMap(), quality: String? = title.quality, open: () -> Unit) {
    val width = catalogPosterWidth()
    MultimediaCard(title.title, title.poster, catalog, overlay, modifier.width(width), catalogCard = catalogCard,
        posterHeaders = posterHeaders, backdrop = title.backdrop, quality = quality, open = open)
}

@Composable
internal fun TmdbArtwork(
    path: String?, wide: Boolean, catalog: TmdbService, modifier: Modifier, fit: Boolean = false,
    hero: Boolean = false, profile: Boolean = false, flat: Boolean = false, shimmer: Boolean = false,
    providerIcon: Boolean = false,
    headers: Map<String, String> = emptyMap(),
    alternatives: List<ArtworkCandidate> = emptyList(),
    refreshAlternatives: (suspend () -> List<ArtworkCandidate>)? = null,
    lastResort: (suspend () -> ArtworkCandidate?)? = null,
    preferredAlternatives: (suspend () -> List<ArtworkCandidate>)? = null,
    cropAlignment: Alignment = Alignment.Center,
    fillFittedBackdrop: Boolean = false,
    fallback: (@Composable BoxScope.() -> Unit)? = null,
) {
    var bounds by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val target = artworkTarget(bounds.width, bounds.height, fit)
    val outcome = key(catalog, path, wide, hero, profile, target, providerIcon, headers, alternatives) {
        val loaded by produceState(Triple(false, null as android.graphics.Bitmap?, fit)) {
            if (target == null) return@produceState
            val candidates = (listOfNotNull(path?.takeIf(String::isNotBlank)?.let { ArtworkCandidate(it, headers) }) +
                alternatives).distinct()
            suspend fun loadArtwork(candidates: List<ArtworkCandidate>): Pair<android.graphics.Bitmap, Boolean>? =
                candidates.firstNotNullOfOrNull { candidate ->
                    val fitImage = candidate.fit ?: fit
                    val size = artworkTarget(bounds.width, bounds.height, fitImage) ?: return@firstNotNullOfOrNull null
                    catalog.artwork(candidate.url, wide && !fitImage, hero, profile, size, providerIcon, candidate.headers)
                        ?.let { it to fitImage }
                }
            val bitmap = preferredAlternatives?.invoke()?.distinct()?.let { loadArtwork(it) }
                ?: loadArtwork(candidates)
                ?: refreshAlternatives?.invoke()?.distinct()?.filterNot(candidates::contains)?.let { loadArtwork(it) }
                ?: lastResort?.invoke()?.let { loadArtwork(listOf(it)) }
            value = Triple(true, bitmap?.first, bitmap?.second ?: fit)
        }
        loaded
    }
    Box(
        modifier.onSizeChanged { bounds = it }
            .then(if (flat) Modifier else Modifier.clip(RoundedCornerShape(10.dp)))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        val (finished, bitmap, fitImage) = outcome
        if (bitmap != null) {
            val source = remember(bitmap) { bitmap.asImageBitmap() }
            val portraitCover = fillFittedBackdrop && fitImage && bitmap.width < bitmap.height
            if (portraitCover) {
                Image(source, null, Modifier.matchParentSize(), alpha = .35f, contentScale = ContentScale.Crop)
            }
            Image(source, contentDescription = null, Modifier.matchParentSize(),
                alignment = if (portraitCover) Alignment.CenterEnd else if (fitImage) Alignment.Center else cropAlignment,
                contentScale = if (fitImage) ContentScale.Fit else ContentScale.Crop)
        }
        else if (shimmer && !finished && (!path.isNullOrBlank() || alternatives.isNotEmpty() || refreshAlternatives != null)) {
            val phase = rememberShimmerPhase(animateOnTv = hero)
            Box(Modifier.matchParentSize().shimmerPlaceholder(phase))
        } else if (fallback != null && (finished || path.isNullOrBlank() && alternatives.isEmpty())) {
            fallback()
        } else if (!hero && !fit && (finished || path.isNullOrBlank() && alternatives.isEmpty())) ThumbnailPlaceholder(Modifier.align(Alignment.Center))
    }
}

internal data class ArtworkCandidate(val url: String, val headers: Map<String, String>, val fit: Boolean? = null)
