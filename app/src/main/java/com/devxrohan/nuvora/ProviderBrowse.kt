package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch


@Composable
internal fun ProviderBrowseScreen(
    store: ProviderRepository,
    catalog: ProviderCatalog,
    artwork: TmdbService,
    tmdbKey: String,
    search: Boolean,
    remote: Boolean,
    searchHistory: SearchHistory,
    foreground: Boolean = true,
    focusSearchOnEntry: Boolean = false,
    searchFocusRequest: Int = 0,
    homeSearchOnly: Boolean = false,
    heroActions: HeroActions<ProviderTitle>,
    homeSearchAction: @Composable () -> Unit,
    watchHistory: List<HistoryItem>,
    syncedProgress: List<SyncProgressItem>,
    syncFailed: Boolean,
    reloadSync: () -> Unit,
    openSync: (SyncProgressItem) -> Unit,
    onResume: (HistoryItem) -> Unit,
    onRemove: (HistoryItem) -> Unit,
    onClearHistory: () -> Unit,
    preferredLanguages: Set<String> = emptySet(),
    preferredMediaFilters: Set<CatalogSearchFilter> = emptySet(),
    onWatchInfo: (HistoryItem) -> Unit,
    openProviders: () -> Unit,
    openDownloads: () -> Unit,
    addons: AddonRepository?,
    nuvioKey: String?,
    openAddon: (AddonMedia) -> Unit,
    openNuvio: (TmdbTitle) -> Unit,
    openTitle: (ProviderTitle) -> Unit,
) {
    val installed by store.installed.collectAsState()
    val repositories by store.repositories.collectAsState()
    val pins by store.homePins.collectAsState()
    val recent by searchHistory.items.collectAsState()
    var ready by remember { mutableStateOf(false) }
    val providers = remember(installed, repositories, search, ready) {
        store.registeredProviders(includeStartupCache = !ready).filter { search || it.hasHome }
    }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var suggestionPanel by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val firstMatchFocus = remember { FocusRequester() }
    var moveToResults by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(if (search) null else store.homeProviderKey()) }
    var choosing by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    var chosenProviders by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var providerResults by remember { mutableStateOf(RankedProviderSearch(emptyList(), emptyList())) }
    val resultRows = providerResults.sections
    val bestMatches = providerResults.bestMatches
    var extraRows by remember { mutableStateOf<List<CatalogSearchSection>>(emptyList()) }
    var searchIssues by remember { mutableStateOf<List<Pair<ProviderRef, String>>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var selectedFilter by rememberSaveable { mutableStateOf(CatalogSearchFilter.All) }
    var home by remember { mutableStateOf<ProviderHomeState>(ProviderHomeState.Loading()) }
    var homeOwner by remember { mutableStateOf<String?>(null) }
    var lastRefresh by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val active = providers.firstOrNull { it.key == selected } ?: if (search) null else providers.maxByOrNull { provider ->
        val language = provider.language?.let(::languageCodeOf) ?: provider.language
        (if (language != null && language in preferredLanguages) 2 else 0) +
            (if (preferredMediaFilters.any { it.accepts(provider) }) 1 else 0)
    }
    val providerOptions = remember(providers, addons, nuvioKey) {
        buildList {
            addAll(providers.map { SearchProviderOption(it.key, it.name, it.iconUrl) })
            if (addons != null) add(SearchProviderOption("catalog:stremio", "Stremio", null))
            if (nuvioKey != null) add(SearchProviderOption("catalog:nuvio", "Nuvio", null))
        }
    }
    val scopedProvider = if (homeSearchOnly) providers.firstOrNull { it.key == store.homeProviderKey() }
        ?: providers.firstOrNull(ProviderRef::hasHome) else null
    val term = submitted
    val typed = query.trim()
    val showSuggestions = suggestionPanel && (typed != term || term.isEmpty())
    val recents = if (search && (showSuggestions || term.isEmpty()))
        matchingSearchHistory(recent, typed, if (typed.isEmpty()) 10 else 4) else emptyList()
    val suggestions = catalogTitleSuggestions(artwork, tmdbKey, typed, foreground && search && showSuggestions)

    fun submit(text: String) {
        val normalized = text.trim()
        if (normalized.length < 2) return
        query = normalized
        if (submitted == normalized && failure != null) retry++
        submitted = normalized
        suggestionPanel = false
        moveToResults = remote
        searchHistory.record(normalized)
        focus.clearFocus(force = true)
    }

    LaunchedEffect(store, retry) {
        try {
            store.restore()
            restoreError = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            restoreError = error.message ?: "Couldn't load installed providers"
        } finally {
            ready = true
        }
    }
    LaunchedEffect(catalog, active, search, retry, ready) {
        if (search) return@LaunchedEffect
        expanded = null
        val refresh = lastRefresh != retry
        lastRefresh = retry
        val provider = active
        homeOwner = provider?.key
        if (provider == null) {
            home = ProviderHomeState.NoProvider
            return@LaunchedEffect
        }
        val cached = catalog.cachedHome(provider).orEmpty()
        home = ProviderHomeState.Loading(cached)
        if (!ready) return@LaunchedEffect
        var latest = cached
        home = loadProviderHome(provider, cached, lastPublished = { latest }) {
            catalog.home(it, refresh = refresh) { sections ->
                if (cached.isEmpty()) {
                    latest = sections
                    home = ProviderHomeState.Loading(sections)
                }
            }
        }
    }
    LaunchedEffect(catalog, providers, scopedProvider, chosenProviders, term, search, retry, selectedFilter, addons, nuvioKey, ready) {
        if (!search || !ready) return@LaunchedEffect
        providerResults = RankedProviderSearch(emptyList(), emptyList())
        extraRows = emptyList()
        searchIssues = emptyList()
        failure = null
        searchLoading = term.length >= 2
        if (!searchLoading) return@LaunchedEffect
        try {
            coroutineScope {
                val targets = (if (homeSearchOnly) listOfNotNull(scopedProvider) else providers.filter { chosenProviders?.contains(it.key) != false }).filter { provider ->
                    (provider.kinds.isEmpty() && provider.contentTypes.isEmpty()) || selectedFilter.accepts(provider)
                }
                val searchStremio = addons.takeIf {
                    !homeSearchOnly && chosenProviders?.contains("catalog:stremio") != false
                }
                val searchNuvio = nuvioKey.takeIf {
                    !homeSearchOnly && chosenProviders?.contains("catalog:nuvio") != false &&
                        selectedFilter in setOf(CatalogSearchFilter.All, CatalogSearchFilter.Movies, CatalogSearchFilter.Shows, CatalogSearchFilter.Documentaries)
                }
                val includeExtra = searchStremio != null || searchNuvio != null
                val completed = sortedMapOf<Int, ProviderSection>()
                var answered = 0
                val cloud = launch {
                    val issues = sortedMapOf<Int, Pair<ProviderRef, String>>()
                    catalog.searchAll(targets, term, onFailure = { index, provider, issue ->
                        issues[index] = provider to issue
                        searchIssues = issues.values.toList()
                    }) { index, section ->
                        answered++
                        val filtered = section.titles.filter { selectedFilter.accepts(it.kind, it.contentType) }
                        if (filtered.isNotEmpty()) {
                            completed[index] = section.copy(titles = filtered)
                            providerResults = rankProviderSearch(term, completed.values)
                        }
                    }
                }
                val extra = if (includeExtra) launch {
                    searchAdditionalCatalogs(term, searchStremio, artwork, searchNuvio) { section ->
                        if (section != null) answered++
                        val hasTitles = when (section) {
                            is CatalogSearchSection.Stremio -> section.titles.isNotEmpty()
                            is CatalogSearchSection.Nuvio -> section.titles.isNotEmpty()
                            null -> false
                        }
                        if (section != null && hasTitles) {
                            val filtered = when (section) {
                                is CatalogSearchSection.Stremio -> section.copy(titles = section.titles.filter { selectedFilter.accepts(it.item.kind, it.type) })
                                is CatalogSearchSection.Nuvio -> section.copy(titles = section.titles.filter { selectedFilter.accepts(MediaKind.from(it.kind), it.searchContentType) })
                            }
                            if (when (filtered) {
                                is CatalogSearchSection.Stremio -> filtered.titles.isNotEmpty()
                                is CatalogSearchSection.Nuvio -> filtered.titles.isNotEmpty()
                            }) extraRows = (extraRows + filtered).sortedBy(CatalogSearchSection::key)
                        }
                    }
                } else null
                listOfNotNull(cloud, extra).joinAll()
                if (answered == 0 && (targets.isNotEmpty() || includeExtra)) {
                    failure = searchIssues.singleOrNull()?.second ?: "Couldn't get search results"
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = providerFailureMessage(error)
        } finally {
            searchLoading = false
        }
    }
    LaunchedEffect(moveToResults, resultRows.isNotEmpty(), extraRows.isNotEmpty()) {
        if (search && moveToResults && (resultRows.isNotEmpty() || extraRows.isNotEmpty())) {
            withFrameNanos { }
            if (runCatching { firstMatchFocus.requestFocus() }.getOrDefault(false)) moveToResults = false
        }
    }
    val rows = if (search) resultRows else if (homeOwner == active?.key) home.rows else emptyList()
    val loading = if (search) searchLoading else homeOwner != active?.key || home is ProviderHomeState.Loading

    val featured = if (search) null else rows.firstOrNull { it.name.equals("Trending", ignoreCase = true) }
    val hero = if (search) emptyList() else (featured ?: rows.firstOrNull())?.titles.orEmpty().take(7)
    BackHandler(expanded != null) { expanded = null }
    var watchActionsFor by remember { mutableStateOf<String?>(null) }
    var watchCardBounds by remember { mutableStateOf<Rect?>(null) }
    var browseCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun showWatchActions(key: String?) {
        watchActionsFor = key
        watchCardBounds = null
    }
    BackHandler(watchActionsFor != null) { showWatchActions(null) }
    LaunchedEffect(watchHistory, watchActionsFor) {
        val card = watchActionsFor ?: return@LaunchedEffect
        if (watchHistory.none { it.item.url == card }) showWatchActions(null)
    }
    val listState = rememberLazyListState()
    val browseScope = rememberCoroutineScope()
    val visibleSuggestions = suggestions.excludeSearchHistory(recents) { it }
    val firstProvider = rows.firstOrNull { it.titles.isNotEmpty() }
    val dismissOutsideWatchCard = if (!search && watchActionsFor != null) {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val press = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                        ?: continue
                    val coordinates = browseCoordinates?.takeIf(LayoutCoordinates::isAttached) ?: continue
                    if (watchCardBounds?.contains(coordinates.localToRoot(press.position)) != true) showWatchActions(null)
                }
            }
        }
    } else Modifier
    Column(Modifier.fillMaxSize().onGloballyPositioned { browseCoordinates = it }.then(dismissOutsideWatchCard)) {
        if (search) CatalogSearchBox(
            query = query, label = if (homeSearchOnly) scopedProvider?.name?.let { "Search $it" } ?: "Search provider" else "Search",
            requester = searchFocus, autoFocus = focusSearchOnEntry,
            change = { query = it; suggestionPanel = true; moveToResults = false },
            submit = ::submit, options = { filtersOpen = true },
            filtered = selectedFilter != CatalogSearchFilter.All || chosenProviders != null,
            recents = recents.take(6), suggestions = visibleSuggestions.take(6),
            clearHistory = searchHistory::clear,
            focusBelow = { runCatching { firstMatchFocus.requestFocus() }.getOrDefault(false) },
            focusChanged = { if (it && (typed != term || term.isEmpty())) suggestionPanel = true },
            focusRequest = searchFocusRequest,
        )
        val shelves = if (featured == null) rows else rows.filterNot { it === featured }
        val selectedShelf = shelves.firstOrNull { it.name == expanded }
        val errorMessage = restoreError ?: if (search) failure else (home as? ProviderHomeState.Failed)?.message
        val showCenteredError = remote && errorMessage != null && hero.isEmpty() && rows.isEmpty() &&
            extraRows.isEmpty() && (search || watchHistory.isEmpty() && syncedProgress.isEmpty() && !syncFailed)
        val initialLoading = !search && hero.isEmpty() && (!ready || (loading && active != null))
        val noProviders = ready && providers.isEmpty() && (!search || addons == null && nuvioKey == null)
        val centerEmptyHome = !search && noProviders && errorMessage == null && hero.isEmpty() &&
            rows.isEmpty() && extraRows.isEmpty() && watchHistory.isEmpty() && syncedProgress.isEmpty() && !syncFailed
        val emptyProviders: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (installed.isEmpty()) "No providers installed" else "No providers available for this screen",
                    style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                OutlinedButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = openProviders) {
                    Text(appStringResource(R.string.app_text_manage_extensions))
                }
                if (!search && !remote) OutlinedButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = openDownloads) {
                    Text(appStringResource(R.string.ui_go_to_downloads))
                }
            }
        }
        val content: @Composable (Dp) -> Unit = { topPadding ->
            if (showCenteredError && errorMessage != null) {
                Box(Modifier.fillMaxSize().padding(top = topPadding), contentAlignment = Alignment.Center) {
                    ProviderIssueCard(errorMessage, { retry++ }, context = if (search) null else active?.name)
                }
            } else if (centerEmptyHome) {
                Box(Modifier.fillMaxSize().padding(top = topPadding), contentAlignment = Alignment.Center) {
                    emptyProviders()
                }
            } else LazyColumn(Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(top = topPadding, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (search && (loading || !ready)) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
                    if (hero.isNotEmpty()) item(key = "home-hero") { ProviderHero(hero, artwork, catalog, remote, heroActions) }
                    else if (initialLoading) item(key = "home-hero") { HomeHeroPlaceholder(remote) }
                    if (!search && watchHistory.isNotEmpty()) item {
                        ContinueWatchingShelf(watchHistory, artwork, onResume, onRemove, onWatchInfo, onClearHistory,
                            actionsFor = watchActionsFor, showActions = ::showWatchActions,
                            onActionCardBounds = { watchCardBounds = it })
                    }
                    if (!search && (syncedProgress.isNotEmpty() || syncFailed)) item(key = "trakt-progress") {
                        SyncedProgressShelf(syncedProgress, syncFailed, reloadSync, openSync)
                    }
                    if (initialLoading && errorMessage == null) items(2, key = { "pending-shelf:$it" }) {
                        CatalogShelfPlaceholder(showHeading = true, posterWidth = if (remote) televisionBrowseMetrics().posterWidth else 138.dp)
                    }
                    if (errorMessage != null) item {
                        ProviderIssueCard(errorMessage, { retry++ }, context = if (search) null else active?.name)
                        if (!search && !remote) OutlinedButton(onClick = openDownloads, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(appStringResource(R.string.ui_go_to_downloads))
                        }
                    } else if (noProviders) item {
                        emptyProviders()
                    } else if (!loading && rows.isEmpty() && extraRows.isEmpty() && (!search || term.length > 1)) item {
                        Text(appStringResource(R.string.app_text_no_results), Modifier.padding(horizontal = 16.dp))
                    }
                    if (search && bestMatches.isNotEmpty()) item(key = "search-best-matches") {
                        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
                        SearchResultShelf(appStringResource(R.string.catalog_search_best_matches), null,
                            bestMatches, ProviderTitle::key, rowState, firstFocus = firstMatchFocus) { title, modifier ->
                            ProviderPoster(title, artwork, modifier) {
                                suggestionPanel = false
                                searchHistory.record(term)
                                openTitle(title)
                            }
                        }
                    }
                    items(shelves, key = { "provider-row:${it.id}" }) { section ->
                        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
                        val titles = section.titles.distinctBy(ProviderTitle::key)
                        if (search) {
                            SearchResultShelf(section.name, "CloudStream", titles, ProviderTitle::key, rowState,
                                firstFocus = firstMatchFocus.takeIf { bestMatches.isEmpty() && section === firstProvider }) { title, modifier ->
                                ProviderPoster(title, artwork, modifier) {
                                    suggestionPanel = false
                                    searchHistory.record(term)
                                    openTitle(title)
                                }
                            }
                        } else {
                            val viewAll = remember { FocusRequester() }
                            ProviderBrowseSection(section.name, expand = { expanded = section.name }, shelfState = rowState,
                                viewAllFocus = viewAll.takeIf { remote }) {
                                LazyRow(Modifier.focusGroup(), state = rowState, contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(titles, key = ProviderTitle::key, contentType = { "poster" }) { title ->
                                        val focus = if (remote) Modifier.focusProperties { up = viewAll } else Modifier
                                        ProviderPoster(title, artwork, focus, catalogCard = true) { openTitle(title) }
                                    }
                                }
                            }
                        }
                    }
                    items(extraRows, key = { "catalog-row:${it.key}" }) {
                        AdditionalCatalogSection(it, artwork,
                            openAddon = { item -> suggestionPanel = false; openAddon(item) },
                            openNuvio = { title -> suggestionPanel = false; openNuvio(title) },
                            firstFocus = firstMatchFocus.takeIf { _ -> shelves.isEmpty() && it.key == extraRows.firstOrNull()?.key })
                    }
            }
        }
        if (search) content(0.dp)
        else if (selectedShelf != null) key(selectedShelf.id) {
            ExploreGrid(selectedShelf.name, ExplorePage(selectedShelf.titles, false), ProviderTitle::key,
                load = { ExplorePage(emptyList(), false) }, close = { expanded = null }) { title, _ ->
                MultimediaCard(title.name, title.poster, artwork, false, Modifier.fillMaxWidth(), catalogCard = true,
                    posterHeaders = title.posterHeaders) { openTitle(title) }
            }
        } else CatalogBrowseFrame(listState, hero.isNotEmpty() || initialLoading, title = null,
            actions = {
                CatalogSelector(active?.name ?: "Provider") {
                    if (providers.isEmpty()) openProviders() else choosing = true
                }
                homeSearchAction()
            }, content = content)
    }
    if (filtersOpen) SearchFilterSheet(selectedFilter, { selectedFilter = it }, close = { filtersOpen = false },
        providers = if (homeSearchOnly) emptyList() else providerOptions,
        chosen = chosenProviders?.toSet(),
        setProviders = if (homeSearchOnly) null else { keys -> chosenProviders = keys?.let { ArrayList(it) } },
        scopedProvider = scopedProvider?.let { SearchProviderOption(it.key, it.name, it.iconUrl) }, artwork = artwork)
    if (choosing) ProviderPicker(
        providers, active, artwork, remote, pins, store::toggleHomePin, store, installed,
        settingsApplied = { plugin -> if (active?.file == plugin.file) retry++ },
        close = { choosing = false },
    ) {
        if (!search && it != null) retry++
        if (!search && it?.key != active?.key) browseScope.launch { listState.scrollToItem(0) }
        selected = it?.key
        if (!search) store.setHomeProviderKey(selected)
        choosing = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderPicker(
    providers: List<ProviderRef>,
    active: ProviderRef?,
    artwork: TmdbService,
    remote: Boolean,
    pins: Set<String>,
    togglePin: (String) -> Unit,
    store: ProviderRepository,
    installed: List<InstalledPlugin>,
    settingsApplied: (InstalledPlugin) -> Unit,
    close: () -> Unit,
    choose: (ProviderRef?) -> Unit,
) {
    val owners = remember(installed) {
        installed.filter { it.hasSettings && it.error == null }.associateBy(InstalledPlugin::file)
    }
    var editing by remember { mutableStateOf<CloudStreamScreen.Settings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val pickerState = rememberSaveableStateHolder()
    val content: @Composable () -> Unit = {
        val screen = editing
        if (screen != null) {
            CloudStreamExtensionDialog(store, screen, embeddedInPicker = true,
                settingsApplied = { settingsApplied(screen.plugin) }) { failure ->
                editing = null
                error = failure
            }
        } else {
            pickerState.SaveableStateProvider("provider-list") {
                Column {
                    error?.let {
                        Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            color = MaterialTheme.colorScheme.error)
                    }
                    ProviderPickerContent(providers, active, artwork, remote, pins, togglePin, owners,
                        openSettings = { plugin ->
                            error = null
                            editing = CloudStreamScreen.Settings(plugin)
                        }, choose = choose)
                }
            }
        }
    }
    if (remote && editing == null) AlertDialog(
        onDismissRequest = close,
        title = { Text(appStringResource(R.string.app_text_select_provider)) },
        text = content,
        confirmButton = { TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = close) { Text(appStringResource(R.string.nuvora_close)) } },
    ) else if (remote) {
        content()
    } else ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        if (editing == null) {
            Text(appStringResource(R.string.app_text_select_provider), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
        }
        content()
    }
}

@Composable
private fun ProviderPickerContent(
    providers: List<ProviderRef>, active: ProviderRef?, artwork: TmdbService, remote: Boolean,
    pins: Set<String>, togglePin: (String) -> Unit, owners: Map<java.io.File, InstalledPlugin>,
    openSettings: (InstalledPlugin) -> Unit, choose: (ProviderRef?) -> Unit,
) {
    var category by rememberSaveable { mutableStateOf(CatalogSearchFilter.All) }
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(remote) { if (remote) initialFocus.requestFocus() }
    Column {
        val matches = providers.filter { category.accepts(it) }.sortedByDescending { it.key in pins }
        LazyColumn(Modifier.heightIn(max = if (remote) 240.dp else 400.dp).focusGroup(),
            contentPadding = PaddingValues(bottom = if (remote) 0.dp else 20.dp)) {
            if (matches.isEmpty()) item { Text(appStringResource(R.string.app_text_no_providers_in_this_category), Modifier.padding(20.dp)) }
            items(matches, key = ProviderRef::key) { provider ->
                val pinned = provider.key in pins
                val current = provider.key == active?.key
                val pinLabel = if (pinned) "Unpin provider" else "Pin provider"
                Row(Modifier.fillMaxWidth().padding(horizontal = if (remote) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 56.dp).tvFocusHighlight(MaterialTheme.shapes.medium)
                        .semantics { selected = current }
                        .combinedClickable(role = Role.Button, onClickLabel = if (current) "Refresh provider" else "Select provider",
                            onLongClickLabel = pinLabel, onLongClick = { togglePin(provider.key) }, onClick = { choose(provider) })
                        .background(if (current) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProviderBadge(provider.name, provider.iconUrl, artwork)
                        Text(provider.name, Modifier.weight(1f).padding(start = 12.dp))
                        if (pinned && !remote) Icon(painterResource(R.drawable.ic_action_pin), appStringResource(R.string.app_text_pinned), Modifier.size(19.dp))
                        if (current) Icon(painterResource(R.drawable.ic_action_check), appStringResource(R.string.app_text_active_provider),
                            Modifier.padding(start = 10.dp).size(21.dp))
                    }
                    owners[provider.file]?.let { plugin ->
                        ManagerIcon(R.drawable.ic_nav_settings, "Extension settings for " + provider.name) {
                            openSettings(plugin)
                        }
                    }
                    if (remote) IconButton(onClick = { togglePin(provider.key) }, modifier = Modifier.tvFocusHighlight()) {
                        Icon(painterResource(R.drawable.ic_action_pin), pinLabel,
                            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = if (remote) 0.dp else 20.dp)
            .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatalogSearchFilter.entries.forEach { kind ->
                CatalogChoiceChip(category == kind, { category = kind }, label = { Text(kind.displayLabel()) },
                    modifier = if (kind == CatalogSearchFilter.All) Modifier.focusRequester(initialFocus) else Modifier)
            }
        }
    }
}

