package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun <T> ExploreCatalogSearch(
    label: String,
    catalogKey: Any,
    history: SearchHistory,
    artwork: TmdbService,
    tmdbKey: String,
    itemKey: (T) -> String,
    titleOf: (T) -> TmdbTitle,
    search: suspend (String, Int) -> ExplorePage<T>,
    searchProviders: List<SearchProviderOption> = emptyList(),
    scopedProvider: SearchProviderOption? = null,
    supportedTypes: Set<CatalogSearchFilter>? = null,
    scopedSearch: (suspend (String, Int, Set<String>) -> ExplorePage<T>)? = null,
    open: (T) -> Unit,
    browse: @Composable (submitRecent: (String) -> Unit, openSearch: () -> Unit) -> Unit,
) {
    var searching by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(CatalogSearchFilter.All) }
    var filtersOpen by remember { mutableStateOf(false) }
    var selectedProviders by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf<String?>(null) }
    var cachedPage by remember(catalogKey, filter, selectedProviders) { mutableStateOf<Pair<String, ExplorePage<T>>?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val remote = usesTelevisionLayout()
    val field = remember { FocusRequester() }
    val firstMatch = remember { FocusRequester() }
    val searchRequest by rememberUpdatedState(search)
    val historyItems by history.items.collectAsState()
    val term = query.trim()

    fun submit(value: String) {
        val normalized = value.trim()
        if (normalized.length < 2) return
        query = normalized
        submitted = normalized
        history.record(normalized)
        keyboard?.hide()
        searching = true
        focus.clearFocus()
    }

    fun back() {
        keyboard?.hide()
        submitted = null
        query = ""
        searching = false
        focus.clearFocus()
    }

    BackHandler(searching, onBack = ::back)
    Column(Modifier.fillMaxSize().pageEntrance(searching).then(if (searching) Modifier.statusBarsPadding() else Modifier)) {
        if (!searching) {
            Box(Modifier.weight(1f)) { browse(::submit) { searching = true } }
            return@Column
        }

        val recents = if (submitted == null) matchingSearchHistory(historyItems, term, 6) else emptyList()
        val suggestions by key(artwork, tmdbKey, term, submitted) {
            produceState(emptyList<String>()) {
                if (submitted != null || term.length < 2 || !hasTmdbCatalog(tmdbKey)) return@produceState
                val cached = artwork.cachedTitleSuggestions(term, tmdbKey)
                if (cached != null) { value = cached; return@produceState }
                delay(160)
                value = fetchExplorePage { ExplorePage(artwork.titleSuggestions(term, tmdbKey), false) }
                    .getOrNull()?.titles.orEmpty()
            }
        }
        CatalogSearchBox(query, label, field, autoFocus = submitted == null, change = {
            query = it
            submitted = null
        }, submit = ::submit, options = { filtersOpen = true }, filtered = filter != CatalogSearchFilter.All || selectedProviders != null,
            recents = recents, suggestions = suggestions.excludeSearchHistory(recents) { it }.take(6),
            clearHistory = history::clear,
            focusBelow = { runCatching { firstMatch.requestFocus() }.getOrDefault(false) })
        if (filtersOpen) SearchFilterSheet(filter, { filter = it }, close = { filtersOpen = false }, scopedProvider = scopedProvider,
            providers = searchProviders, chosen = selectedProviders?.toSet(), artwork = artwork,
            setProviders = if (scopedSearch == null) null else { keys -> selectedProviders = keys?.let { ArrayList(it) } })
        val results = submitted
        if (results != null) {
            key(catalogKey, filter, results, selectedProviders) {
                ExploreGrid(scopedProvider?.name ?: "Stremio", cachedPage?.takeIf { it.first == results }?.second,
                    itemKey, load = { page ->
                        if (filter != CatalogSearchFilter.All && supportedTypes?.contains(filter) == false) {
                            return@ExploreGrid ExplorePage(emptyList(), false)
                        }
                        val chosen = selectedProviders
                        val reply = if (scopedSearch != null && chosen != null) {
                            scopedSearch(results, page, chosen.toSet())
                        } else searchRequest(results, page)
                        val matches = reply.titles.filter { item ->
                            val title = titleOf(item)
                            filter.accepts(if (title.anilist) MediaKind.anime else MediaKind.from(title.kind), title.searchContentType ?: title.kind.takeUnless { title.anilist })
                        }
                        reply.copy(titles = matches).also { if (page == 1) cachedPage = results to it }
                    }, close = null, searchShelf = true, firstSearchFocus = firstMatch) { item, modifier ->
                    val title = titleOf(item)
                    val width = if (remote) televisionBrowseMetrics().posterWidth else 138.dp
                    MultimediaCard(title.title, title.poster, artwork, overlay = false, modifier.width(width)) { open(item) }
                }
            }
        }
    }
}

