package com.devxrohan.nuvora

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal enum class StudioMode(val label: String, val description: String) {
    Prompt("Prompt", "Describe a title, a genre, or a mood."),
    Mix("My Mix", "Find new picks using your recent watches and Watchlist."),
    Similar("Similar titles", "Build a row around a movie or series you already like."),
    Person("Cast & crew", "Explore credits for an actor, director, or creator."),
    Genre("Genre", "Start with a genre and choose movies, TV, or both."),
    Unwatched("Unwatched", "Find catalog picks outside your recorded watch history."),
    Top("Top rated", "Explore highly rated movies and series."),
    Recent("New releases", "Browse recent movie releases and TV premieres."),
}

internal enum class StudioGenre(val label: String, val movie: Int?, val series: Int?) {
    Action("Action", 28, 10759),
    Adventure("Adventure", 12, 10759),
    Comedy("Comedy", 35, 35),
    Crime("Crime", 80, 80),
    Documentary("Documentary", 99, 99),
    Drama("Drama", 18, 18),
    Fantasy("Fantasy", 14, 10765),
    Horror("Horror", 27, null),
    Mystery("Mystery", 9648, 9648),
    Romance("Romance", 10749, null),
    SciFi("Sci-fi", 878, 10765),
    Thriller("Thriller", 53, null),
    Animation("Animation", 16, 16),
}

internal data class StudioLibrary(val recent: List<MediaItem>, val saved: List<MediaItem>) {
    val taste: List<MediaItem> get() = recent.take(8) + saved.take(4)
}

internal class StudioCatalog(private val catalog: TmdbService) {
    private val promptSearch = StudioPrompt(catalog)

    suspend fun generate(
        request: StudioRequest, library: StudioLibrary, apiKey: String, omit: Set<String> = emptySet(),
    ): StudioShelf {
        val count = request.count.coerceIn(4, 16)
        val seen = library.recent.mapNotNull { it.toTmdbTitle()?.key }.toSet()
        val candidates = when (request.mode) {
            StudioMode.Prompt -> promptSearch.search(request, apiKey)
            StudioMode.Mix -> mix(library, request.format, apiKey, count)
            StudioMode.Similar -> similar(request.prompt, request.format, apiKey)
            StudioMode.Person -> catalog.studioPersonTitles(request.prompt, apiKey).map { StudioPick(it, null, "Credited title") }
            StudioMode.Genre -> browse(request.format, apiKey, genre = request.genre).map {
                StudioPick(it, null, request.genre?.label ?: "Popular title")
            }
            StudioMode.Unwatched -> browse(request.format, apiKey).filterNot { it.key in seen }.map {
                StudioPick(it, null, "Outside your recorded watch history")
            }
            StudioMode.Top -> browse(request.format, apiKey, top = true).map {
                StudioPick(it, null, "Top rated in the catalog")
            }
            StudioMode.Recent -> browse(request.format, apiKey, recent = true).map {
                StudioPick(it, null, "Recent release")
            }
        }.filter { request.format.accepts(it.title.kind) }.distinctBy { it.title.key }
        val useFallback = request.mode == StudioMode.Prompt && candidates.isEmpty()
        val available = if (useFallback) mix(library, promptSearch.formatFor(request), apiKey, count)
            .distinctBy { it.title.key } else candidates
        val preferred = available.filterNot { it.title.key in omit }
        val rotating = if (omit.isEmpty()) preferred else preferred.chunked(count).let { chunks ->
            if (chunks.size <= 1) preferred else {
                val offset = (java.time.LocalDate.now().toEpochDay() % chunks.size).toInt()
                (chunks.drop(offset) + chunks.take(offset)).flatten()
            }
        }
        val picks = (rotating + available.filter { it.title.key in omit }).take(count)
        val format = if (request.mode == StudioMode.Prompt) promptSearch.formatFor(request) else request.format
        val exclusions = if (request.mode == StudioMode.Unwatched) omit + seen else omit
        val completed = tmdbLookup { complete(request, format, picks, apiKey, exclusions) } ?: picks
        check(completed.isNotEmpty()) { "No matching titles. Try another title, genre or content type." }
        val name = if (useFallback) "Suggested for you" else when (request.mode) {
            StudioMode.Prompt -> request.prompt.trim().take(54)
            StudioMode.Similar -> "Like ${request.prompt.trim().take(46)}"
            StudioMode.Person -> request.prompt.trim().take(54)
            StudioMode.Genre -> request.genre?.label ?: request.mode.label
            else -> request.mode.label
        }
        return StudioShelf.draft(name.ifBlank { request.mode.label }, request, completed)
    }

    suspend fun complete(request: StudioRequest, format: StudioFormat, picks: List<StudioPick>, apiKey: String,
                         omit: Set<String> = emptySet()): List<StudioPick> {
        val count = request.count.coerceIn(4, 16)
        if (picks.size >= count || request.mode == StudioMode.Person) return picks.take(count)
        if (request.mode == StudioMode.Genre || request.mode == StudioMode.Top || request.mode == StudioMode.Recent) {
            val nextPage = browse(format, apiKey, request.genre, top = request.mode == StudioMode.Top,
                recent = request.mode == StudioMode.Recent, page = 2)
            return (picks + nextPage.filterNot { it.key in omit }.map { StudioPick(it, null, request.genre?.label ?: request.mode.label) })
                .distinctBy { it.title.key }.take(count)
        }
        val used = (picks.map { it.title.key } + omit).toMutableSet()
        val additions = mutableListOf<StudioPick>()
        val related = coroutineScope {
            picks.take(3).map { pick -> async {
                tmdbLookup { catalog.recommendations(pick.title, apiKey, "en-US") }.orEmpty()
            } }.awaitAll().flatten()
        }
        for (title in related) {
            if (format.accepts(title.kind) && used.add(title.key)) additions += StudioPick(title, null, "Related catalog recommendation")
            if (picks.size + additions.size == count) return picks + additions
        }
        if (request.mode == StudioMode.Similar) return picks + additions
        val browseMode = browse(format, apiKey)
        return (picks + additions + browseMode.filter { used.add(it.key) }.map {
            StudioPick(it, null, "Additional catalog recommendation")
        }).take(count)
    }

    private suspend fun mix(library: StudioLibrary, format: StudioFormat, apiKey: String, count: Int): List<StudioPick> = coroutineScope {
        val seeds = library.taste.mapNotNull(MediaItem::toTmdbTitle)
            .filter { !it.anilist }.distinctBy(TmdbTitle::key).take(3)
        val seen = library.recent.mapNotNull { it.toTmdbTitle()?.key }.toSet()
        val recommendations = seeds.map { seed ->
            async {
                tmdbLookup { catalog.recommendations(seed, apiKey, "en-US") }.orEmpty()
                    .map { StudioPick(it, null, "Because you picked ${seed.title}") }
            }
        }.awaitAll().flatten().filter { format.accepts(it.title.kind) && it.title.key !in seen }
        if (recommendations.distinctBy { it.title.key }.size >= count) return@coroutineScope recommendations
        recommendations + browse(format, apiKey).filterNot { it.key in seen }.map {
            StudioPick(it, null, "Popular in the catalog")
        }
    }

    private suspend fun similar(
        query: String, format: StudioFormat, apiKey: String, exact: TmdbTitle? = null,
    ): List<StudioPick> {
        val seed = exact ?: catalog.search(query.trim(), apiKey, 1).titles.firstOrNull()
            ?: error("Couldn't find that title. Try entering its full name and release year.")
        val recommendations = catalog.recommendations(seed, apiKey, "en-US").filter { format.accepts(it.kind) }
        return recommendations.map { StudioPick(it, null, "Similar to ${seed.title}") }
    }

    private suspend fun browse(
        format: StudioFormat, apiKey: String, genre: StudioGenre? = null, top: Boolean = false, recent: Boolean = false, page: Int = 1,
    ): List<TmdbTitle> = coroutineScope {
        val pair = when {
            recent -> listOf(ExploreShelf.NowPlaying, ExploreShelf.AiringToday)
            top -> listOf(ExploreShelf.TopMovies, ExploreShelf.TopTv)
            else -> listOf(ExploreShelf.PopularMovies, ExploreShelf.PopularTv)
        }
        pair.filter { format.accepts(it.kind) }.mapNotNull { shelf ->
            val id = if (shelf.kind == "movie") genre?.movie else genre?.series
            if (genre != null && id == null) return@mapNotNull null
            async { shelf.load(catalog, apiKey, "en-US", ExploreFilters(genreId = id), page).titles }
        }.awaitAll().let { rows ->
            (0 until (rows.maxOfOrNull { it.size } ?: 0)).flatMap { index -> rows.mapNotNull { it.getOrNull(index) } }
        }
    }
}
