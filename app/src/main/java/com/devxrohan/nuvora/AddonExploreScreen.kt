package com.devxrohan.nuvora


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

internal val MediaItem.isHomeCatalogTitle: Boolean get() = syncData["homeCatalog"] == "true"

internal fun MediaItem.asHomeCatalogTitle(): MediaItem = copy(syncData = syncData + ("homeCatalog" to "true"))

internal fun AddonMedia.asHomeCatalogTitle(): AddonMedia = copy(item = item.asHomeCatalogTitle())

internal data class CatalogRow(val addon: InstalledAddon, val catalog: AddonCatalog) {
    val title get() = if (addon.catalogs.count { it.name == catalog.name } <= 1) catalog.name
        else when (catalog.type.lowercase()) {
            "movie" -> catalog.name + " movies"
            "series", "tv" -> catalog.name + " series"
            else -> catalog.name + " · " + catalog.type
        }
    val key get() = addon.catalogKey(catalog)
}

@Composable
internal fun AddonExploreScreen(
    store: AddonRepository,
    artwork: TmdbService,
    history: SearchHistory,
    tmdbKey: String,
    pickMode: (ExploreMode) -> Unit,
    heroActions: HeroActions<AddonMedia>,
    catalogOverride: String? = null,
    extraRowKeys: List<String> = emptyList(),
    extraHomeRow: @Composable (String, Int) -> Unit = { _, _ -> },
    rowOrder: List<String> = emptyList(),
    hiddenRows: Set<String> = emptySet(),
    open: (AddonMedia) -> Unit,
) {
    val continueWatching = LocalCatalogContinueWatching.current
    val installed by store.installed.collectAsState()
    val catalogAddons = remember(installed) {
        installed.filter { it.enabled && it.hasResource("catalog") }
    }
    val preferredKey by store.preferredCatalog.collectAsState()
    val mainKey = catalogOverride ?: preferredKey
    val available = remember(catalogAddons) {
        catalogAddons.flatMap { addon ->
            addon.catalogs.filter { "search" !in it.requiredOptions }.map { CatalogRow(addon, it) }
        }.distinctBy(CatalogRow::key)
    }
    val visibleCatalogs = available.visibleCatalogTitles()
    val mainOptions = remember(visibleCatalogs) { visibleCatalogs.map(CatalogRow::addon).distinctBy(InstalledAddon::streamOrigin) }
    val main = mainOptions.firstOrNull { it.matchesMainCatalog(mainKey) }
    val scopedToCatalog = catalogOverride != null || main != null
    val activeCatalogs = if (main == null) visibleCatalogs else visibleCatalogs.filter { it.addon.streamOrigin == main.streamOrigin }
    var genre by rememberSaveable(mainKey) { mutableStateOf<String?>(null) }
    var year by rememberSaveable(mainKey) { mutableStateOf<String?>(null) }
    val picker = BuildConfig.CATALOG_PREVIEW == "picker"
    var filter by rememberSaveable(catalogOverride) { mutableStateOf(if (picker && catalogOverride == null) "Catalog" else "Genre") }
    val years = remember(activeCatalogs) { activeCatalogs.flatMap { it.catalog.years }.distinct().sortedDescending() }
    val genres = remember(activeCatalogs) { activeCatalogs.flatMap { it.catalog.genres }.distinct().sorted() }.visibleCatalogTitles()
    fun rowKey(row: CatalogRow) = if (catalogOverride != null) "catalog-home:${row.key}" else row.key
    val rows = remember(activeCatalogs, genre, year, rowOrder, hiddenRows, catalogOverride) {
        activeCatalogs.filter { row ->
            val catalog = row.catalog
            rowKey(row) !in hiddenRows && catalog.requiredOptions.all { option ->
                (option == "genre" && (genre in catalog.genres || year in catalog.genreYears)) ||
                    (option == "year" && year in catalog.years && year !in catalog.genreYears)
            } && (year == null || year in catalog.years) && (genre == null || genre in catalog.genres)
        }.sortedBy { rowOrder.searchOrder(rowKey(it)) }
    }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val active = rows.firstOrNull { it.key == expanded }

    if (active != null) {
        AddonCatalogGrid(active, store, artwork, genre, year, open) { expanded = null }
        return
    }

    val searchLabel = if (main == null) appStringResource(R.string.catalog_search_addons)
        else appStringResource(R.string.catalog_search_named, main.name)
    ExploreCatalogSearch(searchLabel, installed to mainKey,
        history, artwork, tmdbKey = tmdbKey,
        itemKey = AddonMedia::key, titleOf = AddonMedia::posterTitle,
        search = { term, _ ->
            val results = if (main != null) store.search(term, setOf(main.address), honorMainCatalog = false)
                else if (!scopedToCatalog) store.search(term) else emptyList()
            ExplorePage(results, false)
        },
        searchProviders = if (!scopedToCatalog) catalogAddons.filter { addon -> addon.catalogs.any(AddonCatalog::searchable) }
            .map { SearchProviderOption(it.address, it.name, it.manifest.text("logo")) } else emptyList(),
        scopedProvider = main?.let { SearchProviderOption(it.address, it.name, it.manifest.text("logo")) },
        scopedSearch = if (!scopedToCatalog) ({ term, _, keys, order -> ExplorePage(store.search(term, keys, providerOrder = order), false) }) else null,
        open = open) { _, openSearch ->
        val state = key(mainKey) { rememberLazyListState() }
        var refresh by remember(mainKey) { mutableIntStateOf(0) }
        var handledRefresh by remember(mainKey) { mutableIntStateOf(0) }
        var refreshing by remember(mainKey) { mutableStateOf(false) }
        val featured by key(mainKey) {
            produceState<List<AddonMedia>?>(null, rows, genre, year, refresh) {
                val requested = refresh
                val force = requested != handledRefresh
                refreshing = force
                if (!force) value = null
                try {
                    for (row in rows.take(4)) {
                        val titles = loadAddonShelf(store, row, genre, year, refresh = force)
                        if (!titles.isNullOrEmpty()) {
                            value = titles.take(5)
                            return@produceState
                        }
                    }
                    value = emptyList()
                } finally {
                    handledRefresh = requested
                    refreshing = false
                }
            }
        }
        val homeCatalogs = LocalHomeCatalogChoices.current.takeIf { catalogOverride != null }
        CatalogBrowseFrame(state, heroAtTop = rows.isNotEmpty(), refreshing = refreshing,
            refresh = if (activeCatalogs.isNotEmpty()) ({ refresh++ }) else null, actions = {
            ExploreCatalogSelector(if (catalogOverride != null) ExploreMode.movies else ExploreMode.stremio, pickMode,
                catalogName = main?.name) {
                if (!picker && catalogOverride == null && available.isNotEmpty()) {
                    Text(appStringResource(R.string.stremio_main_catalog), style = MaterialTheme.typography.titleSmall)
                    ExploreInlineChoices(listOf("" to appStringResource(R.string.stremio_all_catalogs)) + mainOptions.map { it.streamOrigin to it.name },
                        main?.streamOrigin.orEmpty()) { store.setMainCatalog(it.ifBlank { null }) }
                    if (main != null && (main.catalogs.none { it.searchable && it.requiredOptions.all { option -> option == "search" } })) {
                        Text(appStringResource(R.string.stremio_catalog_browse_only), style = MaterialTheme.typography.bodySmall)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (homeCatalogs != null || picker && catalogOverride == null) item {
                        CatalogChoiceChip(filter == "Catalog", { filter = "Catalog" },
                            label = { ActionLabel(if (homeCatalogs != null) appStringResource(R.string.catalog_home_source)
                                else main?.name ?: appStringResource(R.string.stremio_main_catalog)) },
                            modifier = LocalCatalogFilterEntry.current)
                    }
                    if (picker || genres.isNotEmpty()) item {
                        CatalogChoiceChip(filter == "Genre", { filter = "Genre" }, label = { ActionLabel(genre ?: "All genres") },
                            modifier = if (picker && catalogOverride == null) Modifier else LocalCatalogFilterEntry.current)
                    }
                    if (picker || years.isNotEmpty()) item {
                        CatalogChoiceChip(filter == "Year", { filter = "Year" }, label = { ActionLabel(year ?: "Year") })
                    }
                }
                if (homeCatalogs != null && filter == "Catalog") {
                    ExploreInlineChoices(homeCatalogs.entries, homeCatalogs.selected, choose = homeCatalogs.select)
                } else if (picker && catalogOverride == null && filter == "Catalog") {
                    ExploreInlineChoices(listOf("" to appStringResource(R.string.stremio_all_catalogs)) +
                        mainOptions.map { it.streamOrigin to it.name }, main?.streamOrigin.orEmpty()) {
                        store.setMainCatalog(it.ifBlank { null })
                    }
                    if (main != null && main.catalogs.none { it.searchable && it.requiredOptions.all { option -> option == "search" } }) {
                        Text(appStringResource(R.string.stremio_catalog_browse_only), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (if (picker) filter == "Year" else years.isNotEmpty() && (filter == "Year" || genres.isEmpty())) {
                    YearChoices(listOf("" to "All years") + years.map { it to it }, year.orEmpty()) {
                        year = it.ifBlank { null }
                        if (year != null) genre = null
                    }
                } else if (picker || genres.isNotEmpty()) {
                    ExploreInlineChoices(listOf("" to "All genres") + genres.map { it to it }, genre.orEmpty()) {
                        genre = it.ifBlank { null }
                        if (genre != null) year = null
                    }
                }
            }
            if (!LocalCatalogOnlyHome.current) CatalogSearchIcon(openSearch)
        }) { topPadding ->
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = topPadding, bottom = navigationEndPadding(24.dp)),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (rows.isNotEmpty()) item(key = "stremio-hero") {
                    val hero = featured?.visibleCatalogTitles()
                    when {
                        hero == null -> HomeHeroPlaceholder(usesTelevisionLayout())
                        hero.isEmpty() -> MissingCatalogHero()
                        else -> CatalogHero(hero.map { title ->
                            CatalogHeroSlide(title.item.title, title.item.bannerUrl ?: title.item.posterUrl,
                                mediaPresentationLabels(title.item), title.item.logoUrl)
                        }, artwork, usesTelevisionLayout(), heroActions.forItems { index: Int -> hero[index] })
                    }
                }
                if (rows.isEmpty()) item {
                    Text(appStringResource(R.string.app_text_no_titles_in_these_catalogs), Modifier.padding(horizontal = 16.dp))
                }
                if (continueWatching != null && activeCatalogs.isNotEmpty()) item(key = "continue-watching") { continueWatching() }
                val builtIn = rows.associateBy(::rowKey)
                val extra = if (catalogOverride != null) extraRowKeys else emptyList()
                val ordered = (rowOrder + extra + builtIn.keys).distinct().filter { it in builtIn || it in extra }
                items(ordered, key = { it }) { key ->
                    val row = builtIn[key]
                    if (row == null) {
                        extraHomeRow(key, refresh)
                        return@items
                    }
                    HomeCardRow(rowKey(row), if (catalogOverride != null) "catalog" else "stremio", "catalog:${row.addon.streamOrigin}") {
                        AddonCatalogShelf(store, artwork, row, genre, year, open, refresh) { expanded = row.key }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
internal fun AddonCatalogGrid(
    active: CatalogRow, store: AddonRepository, artwork: TmdbService, genre: String?, year: String?,
    open: (AddonMedia) -> Unit, close: () -> Unit,
) {
    BackHandler { close() }
    key(active.key) {
        val remote = usesTelevisionLayout()
        val refreshState = rememberPullToRefreshState()
        var refresh by remember(genre, year) { mutableIntStateOf(0) }
        var refreshing by remember(genre, year) { mutableStateOf(false) }
        val modifier = if (remote) Modifier else Modifier.pullToRefresh(isRefreshing = refreshing, state = refreshState, onRefresh = {
            if (!refreshing) {
                refreshing = true
                refresh++
            }
        })
        Box(Modifier.fillMaxSize().browsingStatusBarPadding().then(modifier)) {
            key(genre, year, refresh) {
                val generation = refresh
                var offset by remember { mutableIntStateOf(0) }
                var lastPage by remember { mutableStateOf(emptySet<String>()) }
                ExploreGrid(active.title, null, AddonMedia::key, load = {
                    val titles = try {
                        store.browse(active.addon, active.catalog, skip = offset, genre = genre, year = year,
                            refresh = generation > 0 && offset == 0)
                    } finally {
                        if (refresh == generation) refreshing = false
                    }
                    val next = titles.map(AddonMedia::key).toSet()
                    val hasMore = active.catalog.pageable && next.isNotEmpty() && next != lastPage
                    offset += titles.size
                    lastPage = next
                    ExplorePage(titles, hasMore)
                }, close = { close() }) { title, focus ->
                    AddonPoster(title, artwork, focus.fillMaxWidth(), catalogCard = true) { open(title) }
                }
            }
            if (!remote) PullToRefreshDefaults.LoadingIndicator(
                isRefreshing = refreshing, state = refreshState, modifier = Modifier.align(Alignment.TopCenter),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

private suspend fun loadAddonShelf(store: AddonRepository, row: CatalogRow, genre: String?, year: String?, refresh: Boolean = false): List<AddonMedia>? =
    try { store.browse(row.addon, row.catalog, genre = genre, year = year, refresh = refresh) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }

@Composable
internal fun AddonCatalogShelf(
    store: AddonRepository,
    artwork: TmdbService,
    row: CatalogRow,
    genre: String?,
    year: String?,
    open: (AddonMedia) -> Unit,
    refresh: Int,
    expand: () -> Unit,
) {
    if (filterExplicitContentEnabled() && hasExplicitCatalogContent(row)) return
    var retry by remember { mutableIntStateOf(0) }
    var titles by remember(row, genre, year, retry) { mutableStateOf<List<AddonMedia>?>(null) }
    var failed by remember(row, genre, year, retry) { mutableStateOf(false) }
    LaunchedEffect(row, genre, year, retry, refresh) {
        val latest = loadAddonShelf(store, row, genre, year, refresh = refresh > 0 || retry > 0)
        if (latest != null || titles == null) titles = latest
        failed = titles == null
    }
    val visible = titles?.visibleCatalogTitles()
    if (visible?.isEmpty() == true) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(row.addon.name, style = MaterialTheme.typography.bodySmall)
            }
            if (!visible.isNullOrEmpty()) ShelfViewAll(expand)
        }
        when {
            failed -> TextButton(onClick = { retry++ }, Modifier.padding(horizontal = 16.dp)) { ActionLabel(appStringResource(R.string.app_text_couldn_t_load_catalog_retry)) }
            titles == null -> CatalogShelfPlaceholder()
            else -> MediaHorizontalList(visible.orEmpty(), AddonMedia::key) { item ->
                AddonPoster(item, artwork, Modifier, catalogCard = true) { open(item) }
            }
        }
    }
}

@Composable
internal fun AddonPoster(title: AddonMedia, catalog: TmdbService, modifier: Modifier, catalogCard: Boolean = false, open: () -> Unit) {
    PosterCard(title.posterTitle(), catalog, overlay = false, modifier = modifier, catalogCard = catalogCard, open = open)
}


private fun AddonMedia.posterTitle() = TmdbTitle(
    0, type, item.title, item.posterUrl, item.bannerUrl, item.year?.toString().orEmpty(), item.description.orEmpty(),
    quality = item.syncData["catalogQuality"],
)

@Composable
internal fun AddonExploreDetails(
    preview: AddonMedia,
    store: AddonRepository,
    artwork: TmdbService,
    downloads: DownloadRepository,
    history: HistoryRepository,
    seasonDownloads: SeasonDownloadQueue,
    close: () -> Unit,
    initialEpisodeToken: String? = null,
    preferredSeason: Int? = null,
    selectSeason: (Int) -> Unit = {},
    requestPlayback: (MediaItem, suspend () -> PlaybackLaunch?) -> Unit,
    requestResume: (HistoryItem) -> Unit,
    preference: QualityPreference,
    filter: QualityFilterMode,
    play: (PlaybackLaunch) -> Unit,
    download: (MediaItem, StreamResult) -> Unit,
    bookmarked: Boolean = false,
    bookmark: ((MediaItem, Boolean) -> Unit)? = null,
    requestCatalogPlayback: ((AddonMedia, MediaItem, MediaEpisode?, HistoryItem?) -> Unit)? = null,
    catalogDownloadPage: ((AddonMedia, MediaItem, MediaEpisode?) -> CatalogLinkPage)? = null,
    audioLanguage: String = "",
) {
    val downloaded = rememberDownloadEntries(downloads)
    var issue by remember(preview.key) { mutableStateOf<String?>(null) }
    var retry by remember(preview.key) { mutableIntStateOf(0) }
    val loaded by produceState<Pair<AddonMedia, List<AddonEpisode>>?>(null, preview.key, retry) {
        if (preview.item.kind == MediaKind.movie || preview.item.kind == MediaKind.livestream) {
            value = preview to emptyList()
            return@produceState
        }
        try { value = store.describe(preview) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { issue = "Couldn't load title details" }
    }
    val media = loaded?.first ?: preview
    if (filterExplicitContentEnabled() && hasExplicitCatalogContent(media)) {
        LaunchedEffect(media.key) { close() }
        return
    }
    val episodic = media.item.kind != MediaKind.movie && media.item.kind != MediaKind.livestream
    val episodes = loaded?.second.orEmpty().takeIf { episodic }.orEmpty()
    val standaloneTitle = remember(loaded, episodic, store) {
        episodic && loaded != null && episodes.isEmpty() && store.canPlayTitleWithoutEpisodes(media)
    }
    val catalogItem = media.item.let { if (preview.item.isHomeCatalogTitle) it.asHomeCatalogTitle() else it }
    val item = catalogItem.copy(episodes = episodes.map(AddonEpisode::toMediaEpisode))
    val groups = episodes.groupBy { it.season ?: 0 }
    val recent by history.items.collectAsState()
    val resumePlayback = recent.resumeEntry(listOf(preview.item.url, item.url).distinct())
    var customSeason by remember(preview.key) { mutableStateOf(preferredSeason) }
    var seasonPicker by remember { mutableStateOf(false) }
    val (ascending, reverseOrder) = rememberEpisodeOrder()
    val season = customSeason?.takeIf(groups::containsKey) ?: groups.keys.sorted().firstOrNull { it > 0 } ?: groups.keys.firstOrNull()
    var resume by remember(preview.key, initialEpisodeToken) { mutableStateOf(initialEpisodeToken) }
    var downloadOptions by remember(preview.key) { mutableStateOf<DownloadSourceRequest?>(null) }
    var progressId by remember { mutableStateOf<Long?>(null) }
    var manageId by remember { mutableStateOf<Long?>(null) }

    val detailList = rememberLazyListState()
    val saveEpisodeScroll = rememberEpisodeScrollRestore(detailList, !groups[season].isNullOrEmpty())
    fun playVideo(video: AddonEpisode?) {
        if (video != null) saveEpisodeScroll()
        val episode = video?.toMediaEpisode()
        if (episode != null) selectSeason(episode.season)
        if (requestCatalogPlayback != null) {
            requestCatalogPlayback(media, item, episode, null)
            return
        }
        requestPlayback(episode?.let { episodeMediaItem(item, it) } ?: item) {
            val firstToken = episode?.url ?: media.id
            val completed = mutableSetOf<String>()
            var continuous: ContinuousProviderScan? = null
            val refresh: suspend (String, MediaEpisode?, StreamResult) -> List<StreamResult> = { token, ep, expired ->
                store.refreshSources(media, token, ep?.season, ep?.episode, expired)
            }
            val playback = resolveDirectPlayback(item, media.id, episode, downloads, preference, filter,
                chooseSource = true, refreshSources = refresh, audioLanguage = audioLanguage) { token, ep ->
                if (token != firstToken) store.allSources(media, token, ep?.season, ep?.episode)
                else {
                    val run = startProviderScan { emit ->
                        store.allSources(media, token, ep?.season, ep?.episode,
                            onProgress = { _, _, streams -> emit(streams) })
                    }
                    continuous = run
                    run?.first() ?: store.firstSources(media, token, ep?.season, ep?.episode, completed)
                }
            }
            if (playback == null || playback.stream.appLocalMedia) playback
            else {
                val episodic = playback.copy(streamEpisodeSources = if (episode == null) null
                    else ({ next, emit -> store.episodeSources(media, next, emit) }))
                if (continuous != null) episodic.copy(autoLoadAdditionalSources = true, streamAdditionalSources = continuous?.let { it::updates })
                else episodic.copy(
                    streamAdditionalSources = { emit -> store.allSources(media, firstToken, episode?.season, episode?.episode,
                        excludedOrigins = completed, onProgress = { _, _, streams -> emit(streams) }) },
                    autoLoadAdditionalSources = true,
                )
            }
        }
    }

    fun downloadVideo(episode: AddonEpisode?) {
        val selected = episode?.toMediaEpisode()
        val target = selected?.let { episodeMediaItem(item, it) } ?: item
        if (downloadOptions != null) return
        downloadOptions = DownloadSourceRequest(target.title) { publish ->
            val catalogPage = catalogDownloadPage?.invoke(media, item, selected)
            if (catalogPage != null) {
                catalogPage.sources(selected).collect { publish(target, it) }
            } else {
                val sources = store.allSources(media, episode?.id ?: media.id, episode?.season, episode?.episode,
                    onProgress = { _, _, rows -> publish(target, rows) })
                publish(target, sources)
            }
        }
    }

    LaunchedEffect(loaded, resume) {
        val token = resume ?: return@LaunchedEffect
        if (loaded == null) return@LaunchedEffect
        val video = episodes.firstOrNull { it.id == token }
        resume = null
        if (video == null) issue = "The saved episode is no longer listed"
        else { customSeason = video.season ?: 0; playVideo(video) }
    }

    DetailsScreenDialog(close) {
        val wide = usesTelevisionLayout() || maxWidth >= tabletLayoutWidth
        val inset = if (wide) 32.dp else 16.dp
        Column(Modifier.fillMaxSize()) {
            DetailNavigationBar(close, bookmarked, item) { bookmark?.invoke(item, !bookmarked) }
            val visible = groups[season].orEmpty()
            val television = usesTelevisionLayout()
            val movieOrLive = item.kind == MediaKind.movie || item.kind == MediaKind.livestream
            val showActions = resumePlayback != null || movieOrLive || standaloneTitle ||
                requestCatalogPlayback != null && visible.isNotEmpty()
            val primaryActions: @Composable () -> Unit = {
                Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val playAction: (() -> Unit)? = when {
                        resumePlayback != null -> ({
                            (resumePlayback.season ?: resumePlayback.item.playbackSeason)?.let(selectSeason)
                            val episode = resumePlayback.resumeEpisode(item.episodes)
                            if (requestCatalogPlayback != null && (!episodic || standaloneTitle || episode != null)) {
                                requestCatalogPlayback(media, item, episode, resumePlayback)
                            } else requestResume(resumePlayback)
                        })
                        movieOrLive || standaloneTitle -> ({ playVideo(null) })
                        else -> visible.firstOrNull()?.let { episode -> { playVideo(episode) } }
                    }
                    if (television) TelevisionDetailActions(bookmarked, { bookmark?.invoke(item, !bookmarked) },
                        play = playAction, resume = resumePlayback, releaseItem = item)
                    else if (playAction != null) DetailPlayButton(resumePlayback, play = playAction)
                    if (item.kind == MediaKind.movie) {
                        DetailWatchProgress(resumePlayback)
                        DetailDownloadButton(downloaded.findForItem(item.url),
                            onStart = { downloadVideo(null) }, onManage = { manageId = it.id }, onProgress = { progressId = it.id },
                            modifier = if (television) Modifier.widthIn(min = 150.dp) else Modifier.fillMaxWidth())
                    }
                }
            }
            DetailContentLayout(state = detailList, overview = {
                item {
                    val heading: @Composable () -> Unit = {
                        DetailHeadingActions { Text(item.title, style = MaterialTheme.typography.headlineMedium) }
                        val meta = mediaPresentationLabels(item, tags = 0) + listOfNotNull(item.contentRating)
                        if (meta.isNotEmpty()) Text(meta.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val image = item.bannerUrl?.takeIf(String::isNotBlank) ?: item.posterUrl.takeIf(String::isNotBlank)
                    if (wide) Box(if (television) Modifier else Modifier.padding(horizontal = inset)) { DetailHero(image, artwork, true, poster = item.posterUrl.takeIf(String::isNotBlank), heading = heading) }
                    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MobileDetailArtwork(image, artwork)
                        Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(6.dp)) { heading() }
                    }
                }
                if (television && loaded == null && issue == null) item(key = "loading-details") {
                    DetailMetadataPlaceholder()
                }
                if (television) item(key = "primary-actions", contentType = "actions") { primaryActions() }
                item {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        item.description?.takeIf(String::isNotBlank)?.let { ExpandableText(it) }
                        if (item.tags.isNotEmpty()) Text(item.tags.distinct().take(5).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (!television && loaded == null && issue == null) DetailMetadataPlaceholder()
                        if (loaded == null && issue != null) TextButton(onClick = { issue = null; retry++ }) { ActionLabel(appStringResource(R.string.setup_retry)) }
                    }
                }
                if (!television && showActions) item(key = "primary-actions", contentType = "actions") { primaryActions() }
            }, episodes = {
                if (visible.isNotEmpty()) {
                    item(key = "season-download") {
                        SeasonDownloadAction(item.title, visible.map(AddonEpisode::toMediaEpisode), downloads,
                            Modifier.padding(horizontal = inset), seasonDownloads,
                            enqueue = catalogDownloadPage?.let { createPage ->
                                { episode -> downloads.enqueueCatalogSources(createPage(media, item, episode),
                                    preference, filter, audioLanguage) }
                            }) { episode, publish ->
                                val target = episodeMediaItem(item, episode)
                                val sources = store.allSources(media, episode.url, episode.season, episode.episode,
                                    onProgress = { _, _, found ->
                                        publish(target, orderDownloadSources(found, preference, filter, audioLanguage))
                                    })
                                publish(target, orderDownloadSources(sources, preference, filter, audioLanguage))
                        }
                    }
                    item {
                        ActionFlow(Modifier.padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { seasonPicker = true }, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
                                ActionLabel(if (season != null && season > 0) appStringResource(R.string.ui_season_number, season) else appStringResource(R.string.ui_extra_special_episodes))
                            }
                            OutlinedButton(onClick = reverseOrder, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(if (ascending) R.string.ui_oldest_first else R.string.ui_newest_first)) }
                        }
                    }
                    items(if (ascending) visible else visible.asReversed(), key = AddonEpisode::id) { video ->
                        val target = episodeMediaItem(item, video.toMediaEpisode())
                        val entry = downloaded.findForItem(target.url)
                        Box(Modifier.padding(horizontal = inset)) {
                            DetailEpisodeRow(listOfNotNull(video.episode?.let { "$it." }, video.name).joinToString(" "),
                                video.thumbnail ?: item.bannerUrl, null, artwork, play = { playVideo(video) },
                                watchHistory = history.progressFor(target), focusKey = video.id) {
                                DetailDownloadButton(entry, onStart = { downloadVideo(video) },
                                    onManage = { manageId = it.id }, onProgress = { progressId = it.id }, iconOnly = true)
                            }
                        }
                    }
                }
            })
        }
    }
    if (seasonPicker) SeasonPicker(groups.keys.sorted().map { TmdbSeason(it, if (it > 0) "Season $it" else appStringResource(R.string.ui_extra_special_episodes)) }, season,
        close = { seasonPicker = false }) { customSeason = it.number; selectSeason(it.number) }
    downloadOptions?.let { request ->
        DownloadSourcePickerDialog(request, close = { downloadOptions = null },
            quality = preference, filter = filter, audioLanguage = audioLanguage) { target, chosen ->
            downloadOptions = null
            download(target, chosen)
        }
    }
    DownloadEntryDialogs(downloads, downloaded.firstOrNull { it.id == progressId }, downloaded.firstOrNull { it.id == manageId },
        closeProgress = { progressId = null }, closeManage = { manageId = null },
        play = { target, stream -> play(PlaybackLaunch(target, stream)) })
}
