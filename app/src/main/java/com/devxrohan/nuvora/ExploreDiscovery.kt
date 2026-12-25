package com.devxrohan.nuvora

import java.time.LocalDate
import java.util.Locale

internal data class ExplorePage<T>(val titles: List<T>, val hasMore: Boolean)
internal data class TmdbGenre(val id: Int, val name: String)
internal data class ExploreFilters(val genreId: Int? = null, val year: Int? = null, val rating: Int? = null) {
    val active get() = genreId != null || year != null || rating != null
}

internal enum class ExploreShelf(
    val label: String,
    val kind: String,
    val path: String,
    val order: String = "popularity.desc",
    val alwaysDiscover: Boolean = false,
) {
    Hero("Featured", "movie", "trending/all/day"),
    TrendingMovies("Trending movies", "movie", "trending/movie/week"),
    PopularMovies("Popular movies", "movie", "", alwaysDiscover = true),
    NowPlaying("Now playing", "movie", "movie/now_playing", "release_date.desc"),
    TopMovies("Top-rated movies", "movie", "", "vote_average.desc", true),
    TrendingTv("Trending TV", "tv", "trending/tv/week"),
    PopularTv("Popular TV", "tv", "", alwaysDiscover = true),
    TopTv("Top-rated TV", "tv", "", "vote_average.desc", true),
    OnAir("On the air", "tv", "tv/on_the_air"),
    AiringToday("Airing today", "tv", "tv/airing_today", "first_air_date.desc"),
    ;

    suspend fun load(service: TmdbService, key: String, language: String, filters: ExploreFilters, page: Int,
                     refresh: Boolean = false): ExplorePage<TmdbTitle> {
        if (!alwaysDiscover && !filters.active && language == "en-US") {
            return service.titles(path, key, language, page = page, refresh = refresh)
        }

        val originalLanguage = language.substringBefore('-').lowercase(Locale.ROOT)
        val movie = kind == "movie"
        val parameters = buildMap {
            put("sort_by", order)
            put("include_null_first_air_dates", "false")
            put(if (movie) "release_date.lte" else "first_air_date.lte", LocalDate.now().toString())
            if (!order.contains("release_date") && !order.contains("first_air_date")) {
                val votes = when (originalLanguage) {
                    "en" -> 100
                    "kn", "ml", "bn", "mr", "pa", "gu", "or", "as" -> 10
                    else -> 25
                }
                put("vote_count.gte", votes.toString())
            }
            if (language != "en-US") put("with_original_language", originalLanguage)
            filters.genreId?.let { put("with_genres", it.toString()) }
            filters.year?.let { put(if (movie) "primary_release_year" else "first_air_date_year", it.toString()) }
            filters.rating?.let { put("vote_average.gte", it.toString()) }
        }
        return service.titles("discover/$kind", key, "en-US", page = page, extra = parameters, refresh = refresh)
    }
}
