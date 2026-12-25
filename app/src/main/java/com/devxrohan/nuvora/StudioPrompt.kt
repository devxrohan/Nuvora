package com.devxrohan.nuvora

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

internal class StudioPrompt(private val catalog: TmdbService) {
    fun formatFor(request: StudioRequest): StudioFormat = PromptFilters.parse(request.prompt, request.format).format

    suspend fun search(request: StudioRequest, apiKey: String): List<StudioPick> {
        val original = request.prompt.trim()
        val normalized = original
        val similar = Regex("""\b(?:like|similar to|in the style of|reminds me of)\s+(.+)""", RegexOption.IGNORE_CASE)
        val hindi = Regex("""^(?:mujhe\s+)?(.+?)\s+(?:jaisi|jaisa|jaise|jaisi ki)\b""", RegexOption.IGNORE_CASE)
        val seed = (hindi.find(original) ?: similar.find(normalized))?.groupValues?.get(1)
            ?.substringBefore(',')?.substringBefore(" but ")?.substringBefore(" with ")?.trim()?.trimEnd('.', '?', '!')
        val filter = PromptFilters.parse(normalized, request.format)
        if (!seed.isNullOrBlank()) {
            val title = catalog.search(seed, apiKey, 1).titles.firstOrNull()
            if (title != null) {
                val related = catalog.recommendations(title, apiKey, "en-US")
                    .filter { filter.format.accepts(it.kind) }
                    .map { StudioPick(it, null, "Similar to ${title.title}") }
                if (related.isNotEmpty()) return related
            }
        }
        val words = foldForSearch(normalized).trim()
        if (filter.active || words in setOf("movie", "movies", "tv", "tv shows", "series", "shows", "popular movies", "popular shows")) {
            val matching = discover(filter, apiKey)
            if (matching.isNotEmpty()) return matching
            if (filter.genres.size > 1) {
                val related = discover(filter, apiKey, relaxedGenres = true)
                if (related.isNotEmpty()) return related
            }
        }
        val cleaned = normalized
            .replace(Regex("""^(?:(?:please|i want|i need|find me|show me|recommend me|recommend|suggest me|suggest|give me|watch|some)\s+)+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:movies?|films?|tv shows?|series)\s+(?:called|named)\s+""", RegexOption.IGNORE_CASE), "")
            .trim().trimEnd('.', '?', '!')
        val titles = catalog.search(cleaned.ifBlank { normalized }, apiKey, 1).titles.filter { filter.format.accepts(it.kind) }
        val exact = titles.firstOrNull { foldForSearch(it.title).trim() == foldForSearch(cleaned).trim() }
        if (exact != null) {
            val related = tmdbLookup { catalog.recommendations(exact, apiKey, "en-US") }.orEmpty()
                .filter { filter.format.accepts(it.kind) }
            return (listOf(exact) + related).distinctBy(TmdbTitle::key)
                .map { StudioPick(it, null, if (it.key == exact.key) "Title match" else "Similar to ${exact.title}") }
        }
        if (titles.isNotEmpty()) {
            val related = if (titles.size < request.count) tmdbLookup {
                catalog.recommendations(titles.first(), apiKey, "en-US")
            }.orEmpty().filter { filter.format.accepts(it.kind) } else emptyList()
            return (titles.map { StudioPick(it, null, "Catalog search result") } +
                related.map { StudioPick(it, null, "Similar to ${titles.first().title}") }).distinctBy { it.title.key }
        }
        val topic = cleaned.replace(Regex("""^(?:(?:movies?|films?|tv shows?|series|shows?|something)\s+)?(?:about|with|featuring|set in)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:movies?|films?|tv shows?|series|shows?)$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (topic.isNotBlank()) {
            val terms = topic.replace(Regex("""\b(?:mujhe|chahiye|dikhao|batao|movies?|films?|series|shows?|please|recommend|suggest|watch|some|good|best)\b""",
                RegexOption.IGNORE_CASE), " ").trim().split(Regex("\\s+")).filter { it.length >= 3 }
            val queries = (listOf(topic) + terms.windowed(2).map { it.joinToString(" ") } + terms)
                .distinct().filter { it.length >= 3 }.take(4)
            val matches = coroutineScope {
                queries.map { query -> async { tmdbLookup { catalog.studioKeyword(query, apiKey) } } }.awaitAll().filterNotNull().distinct()
            }
            if (matches.isNotEmpty()) {
                val picks = discover(filter, apiKey, matches.joinToString("|"))
                if (picks.isNotEmpty()) return picks
            }
        }
        if (Regex("""\b(?:recommend|suggest|watch|movies?|films?|shows?|series)\b""", RegexOption.IGNORE_CASE).containsMatchIn(normalized)) {
            val generic = topic.lowercase() in setOf("movies", "movie", "films", "tv shows", "series", "shows",
                "something", "something good", "something to watch", "a movie", "a movie to watch", "movies to watch", "tonight")
            if (generic) return discover(filter, apiKey)
        }
        return emptyList()
    }

    private suspend fun discover(filter: PromptFilters, apiKey: String, keyword: String? = null,
                                 relaxedGenres: Boolean = false): List<StudioPick> = coroutineScope {
        listOf("movie", "tv").filter(filter.format::accepts).mapNotNull { kind ->
            val genres = filter.genres.mapNotNull { if (kind == "movie") it.movie else it.series }.distinct()
            if (filter.genres.isNotEmpty() && genres.isEmpty()) return@mapNotNull null
            async {
                val date = if (kind == "movie") "primary_release_date" else "first_air_date"
                val params = buildMap {
                    put("sort_by", if (filter.topRated) "vote_average.desc" else "popularity.desc")
                    put("vote_count.gte", if (filter.topRated) "100" else "15")
                    put("$date.lte", LocalDate.now().toString())
                    if (genres.isNotEmpty()) put("with_genres", genres.joinToString(if (relaxedGenres) "|" else ","))
                    keyword?.let { put("with_keywords", it) }
                    filter.language?.let { put("with_original_language", it) }
                    filter.fromYear?.let { put("$date.gte", "$it-01-01") }
                    filter.toYear?.let { put("$date.lte", minOf(LocalDate.now().toString(), "$it-12-31")) }
                    filter.minutes?.let { put("with_runtime.lte", it.toString()) }
                    filter.rating?.let { put("vote_average.gte", it.toString()) }
                }
                catalog.titles("discover/$kind", apiKey, "en-US", extra = params).titles
            }
        }.awaitAll().let { pages ->
            (0 until (pages.maxOfOrNull { it.size } ?: 0)).flatMap { index -> pages.mapNotNull { it.getOrNull(index) } }
                .map { StudioPick(it, null, if (relaxedGenres) "Matches at least one requested genre" else "Matches catalog filters") }
        }
    }
}

private data class PromptFilters(
    val format: StudioFormat,
    val genres: List<StudioGenre>,
    val language: String?,
    val fromYear: Int?,
    val toYear: Int?,
    val minutes: Int?,
    val rating: Int?,
    val topRated: Boolean,
) {
    val active get() = genres.isNotEmpty() || language != null || fromYear != null || minutes != null || rating != null || topRated

    companion object {
        fun parse(raw: String, format: StudioFormat): PromptFilters {
            val text = raw.lowercase(java.util.Locale.ROOT)
            fun word(pattern: String) = Regex("\\b(?:$pattern)\\b").containsMatchIn(text)
            val kind = if (format != StudioFormat.Mixed) format else when {
                word("tv shows?|tv series|series|shows?") && !word("movies?|films?") -> StudioFormat.Series
                word("movies?|films?") && !word("tv shows?|tv series|series|shows?") -> StudioFormat.Movies
                else -> format
            }
            val aliases = mapOf(
                StudioGenre.Action to "action|fight|ladai",
                StudioGenre.Adventure to "adventure",
                StudioGenre.Comedy to "comedy|comedies|funny|feel.good|lighthearted|happy|hasi|majedar",
                StudioGenre.Crime to "crime|heist|gangster",
                StudioGenre.Documentary to "documentary|documentaries",
                StudioGenre.Drama to "drama|emotional|sad|heartwarming|tearjerker",
                StudioGenre.Fantasy to "fantasy|magic",
                StudioGenre.Horror to "horror|scary|supernatural|darawani",
                StudioGenre.Mystery to "mystery|detective",
                StudioGenre.Romance to "romance|romantic|love story|pyaar|pyar",
                StudioGenre.SciFi to "sci.fi|science fiction|space|mind.bending|time travel",
                StudioGenre.Thriller to "thrillers?|suspense",
                StudioGenre.Animation to "animation|animated|anime",
            )
            val genres = aliases.filterValues { pattern ->
                word(pattern) && !Regex("\\b(?:no|without|avoid|not)\\s+(?:$pattern)\\b").containsMatchIn(text)
            }.keys.toList()
            val language = mapOf("korean" to "ko", "hindi|bollywood" to "hi", "tamil" to "ta",
                "telugu" to "te", "malayalam" to "ml", "japanese" to "ja", "english" to "en",
                "french" to "fr", "spanish" to "es", "turkish" to "tr").entries.firstOrNull { word(it.key) }?.value
            val decade = Regex("""\b(19[0-9]0|20[0-9]0)s\b""").find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""\b([89]0)s\b""").find(text)?.groupValues?.get(1)?.toIntOrNull()?.plus(1900)
            val year = Regex("""\b(19[0-9]{2}|20[0-9]{2})\b""").find(text)?.value?.toIntOrNull()
            val runtime = Regex("""(?:under|less than|below|within|max)\s+(\d{1,3})\s*(hours?|hrs?|h|minutes?|mins?|m)\b""")
                .find(text)?.let { match -> match.groupValues[1].toInt() * if (match.groupValues[2].startsWith("h")) 60 else 1 }
            val rating = Regex("""\b([5-9])\s*\+""").find(text)?.groupValues?.get(1)?.toIntOrNull()
            val recent = word("recent|new|latest")
            return PromptFilters(kind, genres, language, decade ?: year ?: if (recent) LocalDate.now().year - 1 else null,
                decade?.plus(9) ?: year, runtime, rating, word("top rated|highest rated|best rated|best|acclaimed"))
        }
    }
}
