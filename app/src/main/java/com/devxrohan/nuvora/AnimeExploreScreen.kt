package com.devxrohan.nuvora


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.Year

@Composable
internal fun AnimeExploreScreen(
    catalog: AniListCatalog,
    artwork: TmdbService,
    settings: SettingsState,
    history: SearchHistory,
    titleLanguage: (AnimeTitleLanguage) -> Unit,
    pickMode: (ExploreMode) -> Unit,
    heroActions: HeroActions<TmdbTitle>,
    open: (TmdbTitle) -> Unit,
) {
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    var rating by rememberSaveable { mutableStateOf<Int?>(null) }
    var choice by rememberSaveable { mutableStateOf("Genre") }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val active = expanded?.let { AnimeShelf.valueOf(it) }
    val language = settings.animeTitleLanguage
    val loadShelf: suspend (AnimeShelf, Int) -> ExplorePage<TmdbTitle> = { shelf, page ->
        catalog.shelf(shelf, page, language, genre, year, rating)
    }

    if (active != null) {
        BackHandler { expanded = null }
        key(active, language, genre, year, rating) {
            ExploreGrid(active.title, null, TmdbTitle::key, load = { page -> loadShelf(active, page) }, close = { expanded = null }) { item, focus ->
                PosterCard(item, artwork, false, focus.fillMaxWidth(), catalogCard = true) { open(item) }
            }
        }
        return
    }

    ExploreCatalogSearch(appStringResource(R.string.catalog_search_anime), language, history, artwork,
        tmdbKey = settings.tmdbKey,
        scopedProvider = SearchProviderOption("anilist", "AniList", null),
        compactResults = false,
        supportedTypes = setOf(CatalogSearchFilter.Anime, CatalogSearchFilter.AnimeMovies, CatalogSearchFilter.Ova), itemKey = TmdbTitle::key, titleOf = { it },
        search = { term, page -> catalog.search(term, page, language) }, open = open) { _, openSearch ->
        val state = rememberLazyListState()
        var refresh by remember { mutableIntStateOf(0) }
        var refreshedShelves by remember(language, genre, year, rating) { mutableStateOf<Map<AnimeShelf, Result<ExplorePage<TmdbTitle>>>>(emptyMap()) }
        var refreshing by remember { mutableStateOf(false) }
        val continueWatching = LocalCatalogContinueWatching.current
        LaunchedEffect(refresh, language, genre, year, rating) {
            if (refresh == 0) return@LaunchedEffect
            refreshing = true
            try {
                refreshedShelves = AnimeShelf.entries.associateWith { shelf ->
                    fetchExplorePage { catalog.shelf(shelf, 1, language, genre, year, rating, refresh = true) }
                }
            } finally { refreshing = false }
        }
        CatalogBrowseFrame(state, heroAtTop = true, refreshing = refreshing, refresh = { refresh++ }, actions = {
            ExploreCatalogSelector(ExploreMode.anime, pickMode) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { CatalogChoiceChip(choice == "Genre", { choice = "Genre" }, label = { ActionLabel(genre ?: "Genre") }, modifier = LocalCatalogFilterEntry.current) }
                        item { CatalogChoiceChip(choice == "Year", { choice = "Year" }, label = { ActionLabel(year?.toString() ?: "Year") }) }
                        item { CatalogChoiceChip(choice == "Rating", { choice = "Rating" }, label = { ActionLabel(rating?.let { "$it+" } ?: "Rating") }) }
                        item { CatalogChoiceChip(choice == "Title language", { choice = "Title language" }, label = { ActionLabel(appStringResource(R.string.app_text_title_language)) }) }
                    }
                val filter = choice
                val choices = when (filter) {
                    "Genre" -> (listOf("") + animeGenres).map { it to it.ifEmpty { "All genres" } }
                    "Year" -> listOf("" to "All years") + List(50) { (Year.now().value - it).toString().let { year -> year to year } }
                    "Rating" -> listOf("" to "Any rating") + (5..9).map { it.toString() to "$it+ stars" }
                    else -> listOf("english" to "English", "romaji" to "Romaji", "native" to "Japanese")
                }
                val selected = when (filter) {
                    "Genre" -> genre.orEmpty()
                    "Year" -> year?.toString().orEmpty()
                    "Rating" -> rating?.toString().orEmpty()
                    else -> language.name
                }
                val choose: (String) -> Unit = { value ->
                    when (filter) {
                        "Genre" -> genre = value.ifBlank { null }
                        "Year" -> year = value.toIntOrNull()
                        "Rating" -> rating = value.toIntOrNull()
                        else -> titleLanguage(AnimeTitleLanguage.valueOf(value))
                    }
                }
                key(filter) {
                    if (filter == "Year") YearChoices(choices, selected, choose = choose)
                    else ExploreInlineChoices(choices, selected, choose = choose)
                }
            }
            if (!LocalCatalogOnlyHome.current) CatalogSearchIcon(openSearch)
        }) { topPadding ->
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = topPadding, bottom = navigationEndPadding(24.dp)),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = AnimeShelf.Trending.name) {
                    key(language, genre, year, rating) {
                    AnimeShelfRow(AnimeShelf.Trending, catalog, artwork, loadShelf, open, heroActions,
                        refreshedShelves[AnimeShelf.Trending], beforeShelf = continueWatching) {
                            expanded = AnimeShelf.Trending.name
                        }
                    }
                }
                items(AnimeShelf.entries.filter { it != AnimeShelf.Trending && "anime:${it.name}" !in settings.hiddenHomeRows }
                    .sortedBy { settings.homeRowOrder.searchOrder("anime:${it.name}") }, key = AnimeShelf::name) { shelf ->
                    key(language, genre, year, rating) {
                    AnimeShelfRow(shelf, catalog, artwork, loadShelf, open, heroActions, refreshedShelves[shelf]) { expanded = shelf.name }
                    }
                }
            }
        }
    }

}

@Composable
private fun AnimeShelfRow(
    shelf: AnimeShelf,
    anime: AniListCatalog,
    artwork: TmdbService,
    load: suspend (AnimeShelf, Int) -> ExplorePage<TmdbTitle>,
    open: (TmdbTitle) -> Unit,
    heroActions: HeroActions<TmdbTitle>,
    refreshed: Result<ExplorePage<TmdbTitle>>?,
    beforeShelf: (@Composable () -> Unit)? = null,
    expand: () -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    val loadedPage by produceState<Result<ExplorePage<TmdbTitle>>?>(null, shelf, retry) {
        value = null
        value = fetchExplorePage { load(shelf, 1) }
    }
    val page = refreshed?.takeIf { it.isSuccess } ?: loadedPage
    val result = page
    val titles = result?.getOrNull()?.titles.orEmpty().visibleTvCatalogTitles()
    HomeCardRow("anime:${shelf.name}", "anime") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shelf == AnimeShelf.Trending) {
                when {
                    result == null -> HomeHeroPlaceholder(usesTelevisionLayout())
                    titles.isEmpty() -> MissingCatalogHero()
                    else -> {
                        val featured = remember(titles) { titles.take(5) }
                        val images by produceState<List<CatalogHeroSlide>?>(null, featured) {
                            value = coroutineScope { featured.map { title -> async { anime.hero(title) } }.map { it.await() } }
                        }
                        CatalogHero(images ?: featured.map { it.heroSlide() }, artwork, usesTelevisionLayout(),
                            heroActions.forItems { index: Int -> featured[index] })
                    }
                }
            }
            if (beforeShelf != null) {
                beforeShelf()
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(shelf.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (titles.isNotEmpty()) ShelfViewAll(expand)
            }
            when {
                result == null -> CatalogShelfPlaceholder()
                result.isFailure -> TextButton(onClick = { retry++ }, Modifier.padding(horizontal = 16.dp)) { ActionLabel(appStringResource(R.string.app_text_couldn_t_load_anime_retry)) }
                titles.isEmpty() -> Text(appStringResource(R.string.app_text_no_titles_found), Modifier.padding(horizontal = 16.dp))
                else -> MediaHorizontalList(titles, TmdbTitle::key) { item ->
                    PosterCard(item, artwork, false, catalogCard = true) { open(item) }
                }
            }
        }
    }
}

private val animeGenres = listOf(
    "Action", "Adventure", "Comedy", "Drama", "Ecchi", "Fantasy", "Horror", "Mahou Shoujo", "Mecha", "Music",
    "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller",
)
