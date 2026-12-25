package com.devxrohan.nuvora

import android.os.SystemClock
import android.text.Html
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal enum class AnimeShelf(val title: String, val arguments: String, val initialYear: Int? = null) {
    Trending("Trending right now", "sort: TRENDING_DESC"),
    Recent("Aired recently", "sort: START_DATE_DESC, status_in: [FINISHED, RELEASING]"),
    Season("Top of the season", "season: SUMMER, sort: SCORE_DESC", 2025),
    LastSeason("Best of last season", "season: SPRING, sort: SCORE_DESC", 2025),
    Movies("Movies", "format: MOVIE, sort: SCORE_DESC"),
    ComingSoon("Coming soon", "status: NOT_YET_RELEASED, sort: POPULARITY_DESC"),
}

internal class AniListCatalog {
    private data class CacheEntry(val data: JSONObject, val loadedAt: Long)
    private class RateLimit(val seconds: Long) : IOException("AniList rate limit")
    private val client = AppNetwork.builder().callTimeout(15, TimeUnit.SECONDS)
        .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 3 }).build()
    private val cache = LruCache<String, CacheEntry>(40)
    private val mappingCache = LruCache<Int, CacheEntry>(20)

    suspend fun shelf(
        shelf: AnimeShelf, page: Int, language: AnimeTitleLanguage, genre: String?, year: Int?, rating: Int?,
        refresh: Boolean = false,
    ): ExplorePage<TmdbTitle> {
        val args = JSONObject().put("page", page).put("perPage", 20)
            .put("genre", genre).put("seasonYear", year ?: shelf.initialYear).put("minScore", rating?.times(10))
        val query = """
            query (${'$'}page: Int, ${'$'}perPage: Int, ${'$'}genre: String, ${'$'}seasonYear: Int, ${'$'}minScore: Int) {
                Page(page: ${'$'}page, perPage: ${'$'}perPage) {
                    pageInfo { hasNextPage }
                    media(type: ANIME, ${shelf.arguments}, genre: ${'$'}genre, seasonYear: ${'$'}seasonYear, averageScore_greater: ${'$'}minScore) {
                        $mediaFields
                    }
                }
            }
        """.trimIndent()
        return parsePage(graphql(query, args, refresh), language)
    }

    suspend fun search(term: String, page: Int, language: AnimeTitleLanguage): ExplorePage<TmdbTitle> {
        val query = """
            query (${'$'}search: String, ${'$'}page: Int, ${'$'}perPage: Int) {
                Page(page: ${'$'}page, perPage: ${'$'}perPage) {
                    pageInfo { hasNextPage }
                    media(search: ${'$'}search, type: ANIME, sort: SEARCH_MATCH) { $mediaFields }
                }
            }
        """.trimIndent()
        return parsePage(graphql(query, JSONObject().put("search", term).put("page", page).put("perPage", 20)), language)
    }

    private val detailCache = android.util.LruCache<String, TmdbDetails>(48)
    fun cachedDetails(preview: TmdbTitle): TmdbDetails? = detailCache.get(preview.key)

    suspend fun details(preview: TmdbTitle): TmdbDetails = kotlinx.coroutines.coroutineScope {
        cachedDetails(preview)?.let { return@coroutineScope it }
        val mapping = async { mapping(preview.id) }
        val payload = graphql(
            """
                query (${'$'}id: Int) {
                    Media(id: ${'$'}id, type: ANIME) {
                        $mediaFields
                        startDate { year month day }
                        studios(isMain: true) { nodes { id name } }
                        trailer { id site }
                        characters(sort: ROLE, perPage: 15) {
                            edges { role node { id name { full } image { large } } }
                        }
                        streamingEpisodes { title thumbnail }
                    }
                }
            """.trimIndent(), JSONObject().put("id", preview.id),
        ).optJSONObject("Media") ?: throw IOException("Anime details not found")
        val art = mapping.await()
        val identifiers = art?.optJSONObject("mappings")
        val parsed = title(payload, AnimeTitleLanguage.english) ?: preview
        val title = parsed.copy(
            title = preview.title.ifBlank { parsed.title },
            poster = preview.poster ?: payload.optJSONObject("coverImage")?.text("large"),
            backdrop = preview.backdrop ?: payload.text("bannerImage"),
            imdbId = identifiers?.text("imdb_id"),
            mappedTmdbId = identifiers?.number("themoviedb_id")?.takeIf { it > 0 },
        )
        val episodes = if (title.kind == "tv") animeEpisodes(payload, art?.optJSONObject("episodes")) else null
        val start = payload.optJSONObject("startDate")
        val release = start?.number("year")?.let {
            String.format(Locale.ROOT, "%04d-%02d-%02d", it, start.optInt("month", 1), start.optInt("day", 1))
        }
        val trailer = payload.optJSONObject("trailer")?.takeIf { it.text("site").equals("youtube", ignoreCase = true) }
            ?.text("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
        TmdbDetails(
            title = title,
            releaseDate = release,
            rating = payload.number("averageScore")?.div(10.0),
            duration = payload.number("duration"),
            certification = null,
            director = null,
            genres = payload.optJSONArray("genres")?.let { list ->
                (0 until list.length()).mapNotNull { list.opt(it) as? String }
            }.orEmpty(),
            seasons = if (episodes == null) emptyList() else listOf(TmdbSeason(1, "Season 1")),
            cast = payload.optJSONObject("characters")?.objects("edges").orEmpty().mapNotNull { edge ->
                val character = edge.optJSONObject("node") ?: return@mapNotNull null
                TmdbCredit(character.number("id") ?: return@mapNotNull null,
                    character.optJSONObject("name")?.text("full") ?: return@mapNotNull null,
                    edge.text("role"), character.optJSONObject("image")?.text("large"))
            }.distinctBy(TmdbCredit::id),
            companies = payload.optJSONObject("studios")?.objects("nodes").orEmpty().mapNotNull {
                TmdbCompany(it.number("id") ?: return@mapNotNull null, it.text("name") ?: return@mapNotNull null, null)
            }.distinctBy(TmdbCompany::id),
            trailers = listOfNotNull(trailer?.let { TmdbTrailer(it, "Official Trailer") }),
            status = payload.text("status")?.lowercase()?.replace('_', ' ')?.replaceFirstChar(Char::uppercase),
            originalLanguage = null,
            tagline = null,
            logo = null,
            inlineEpisodes = episodes,
        ).also { detailCache.put(preview.key, it) }
    }

    suspend fun hero(preview: TmdbTitle): CatalogHeroSlide {
        val images = mapping(preview.id)?.objects("images").orEmpty()
        val fanart = images.lastOrNull { it.text("coverType") == "Fanart" }?.text("url")
        val logo = images.lastOrNull { it.text("coverType") == "Clearlogo" }?.text("url")
        return preview.copy(backdrop = fanart ?: preview.backdrop).heroSlide(logo)
    }

    private suspend fun mapping(id: Int): JSONObject? {
        mappingCache.get(id)?.takeIf { SystemClock.elapsedRealtime() - it.loadedAt < 300_000 }
            ?.let { return it.data }
        val url = "https://api.ani.zip/mappings".toHttpUrl().newBuilder()
            .addQueryParameter("anilist_id", id.toString()).build()
        return try {
            client.read(Request.Builder().url(url).build()) { response ->
                if (!response.isSuccessful) null else JSONObject(response.body.string())
            }?.also { mappingCache.put(id, CacheEntry(it, SystemClock.elapsedRealtime())) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun animeEpisodes(media: JSONObject, mapped: JSONObject?): List<TmdbEpisode> {
        val announced = media.number("episodes") ?: 12
        val aired = media.optJSONObject("nextAiringEpisode")?.number("episode")?.takeIf { it > 1 }?.minus(1)
        val mappedCount = mapped?.keys()?.asSequence()?.mapNotNull(String::toIntOrNull)?.maxOrNull() ?: 0
        val count = maxOf(aired ?: announced, mappedCount).coerceIn(0, 5000)
        val streaming = media.objects("streamingEpisodes")
        return (1..count).map { number ->
            val metadata = mapped?.optJSONObject(number.toString())
            val names = metadata?.optJSONObject("title")
            val fallback = streaming.getOrNull(number - 1)
            TmdbEpisode(number, names?.text("en") ?: names?.text("x-jat") ?: names?.text("ja")
                ?: fallback?.text("title") ?: "Episode $number",
                metadata?.text("overview") ?: metadata?.text("summary"),
                metadata?.text("image") ?: fallback?.text("thumbnail"), metadata?.text("airDate"), media.number("duration"))
        }
    }

    private fun parsePage(data: JSONObject, language: AnimeTitleLanguage): ExplorePage<TmdbTitle> {
        val page = data.optJSONObject("Page") ?: throw IOException("AniList returned no catalog")
        val titles = page.objects("media").mapNotNull { title(it, language) }.distinctBy(TmdbTitle::key)
        return ExplorePage(titles, titles.isNotEmpty() && page.optJSONObject("pageInfo")?.optBoolean("hasNextPage") == true)
    }

    private fun title(data: JSONObject, language: AnimeTitleLanguage): TmdbTitle? {
        if (data.optBoolean("isAdult")) return null
        val id = data.number("id") ?: return null
        val titles = data.optJSONObject("title")
        val name = listOf(language.name, "english", "romaji", "native").firstNotNullOfOrNull { titles?.text(it) }
            ?: "Unknown Anime"
        val cover = data.optJSONObject("coverImage")
        val poster = cover?.text("extraLarge") ?: cover?.text("large") ?: cover?.text("medium")
        val overview = data.text("description")?.let {
            Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString().trim()
        }.orEmpty()
        return TmdbTitle(id, if (data.text("format") == "MOVIE") "movie" else "tv",
            name, poster, data.text("bannerImage") ?: poster, data.text("seasonYear").orEmpty(), overview, anilist = true, malId = data.number("idMal"),
            searchContentType = when (data.text("format")) {
                "MOVIE" -> "animemovie"
                "OVA" -> "ova"
                else -> "anime"
            })
    }

    private suspend fun graphql(query: String, vars: JSONObject, refresh: Boolean = false): JSONObject {
        val body = JSONObject().put("query", query).put("variables", vars).toString()
        cache.get(body)?.takeIf { !refresh && SystemClock.elapsedRealtime() - it.loadedAt < 300_000 }?.let { return it.data }
        val request = Request.Builder().url("https://graphql.anilist.co").header("Accept", "application/json")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        var retries = 0
        while (true) {
            try {
                val result = client.read(request) {
                    if (it.code == 429) throw RateLimit(it.header("Retry-After")?.toLongOrNull()?.takeIf { wait -> wait > 0 } ?: 2)
                    if (!it.isSuccessful) throw IOException("AniList HTTP ${it.code}")
                    val response = JSONObject(it.body.string())
                    response.optJSONObject("data") ?: throw IOException("AniList returned no data")
                }
                cache.put(body, CacheEntry(result, SystemClock.elapsedRealtime()))
                return result
            } catch (limit: RateLimit) {
                if (retries++ >= 3) throw limit
                delay(limit.seconds.coerceAtMost(60) * 1000)
            }
        }
    }
}

private const val mediaFields = """
    id idMal
    title { english romaji native }
    coverImage { extraLarge large medium }
    bannerImage description seasonYear format status episodes duration averageScore genres isAdult
    nextAiringEpisode { episode airingAt }
"""
