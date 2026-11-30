package com.devxrohan.nuvora

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

internal data class TmdbTitle(
    val id: Int,
    val kind: String,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val year: String,
    val overview: String,
    val imdbId: String? = null,
    val anilist: Boolean = false,
    val mappedTmdbId: Int? = null,
    val malId: Int? = null,
    val searchContentType: String? = null,
    val rating: Double? = null,
) {
    val key get() = if (anilist) "anilist:$id" else "$kind:$id"
    val playbackTmdbId get() = if (anilist) mappedTmdbId else id
}

internal fun TmdbTitle.toMediaItem() = MediaItem(
    title = title,
    url = key,
    posterUrl = poster.orEmpty(),
    bannerUrl = backdrop,
    description = overview,
    kind = MediaKind.from(kind),
    year = year.toIntOrNull(),
    tmdbId = playbackTmdbId,
    imdbId = imdbId,
    syncData = buildMap {
        if (anilist) put("anilist", id.toString())
        malId?.takeIf { it > 0 }?.let { put("mal", it.toString()) }
    },
    source = if (anilist) "anilist" else "tmdb",
)

internal fun MediaItem.toTmdbTitle(): TmdbTitle? {
    val fromAnime = source == "anilist" && url.startsWith("anilist:")
    val id = (if (fromAnime) url.substringAfter(':').toIntOrNull() else tmdbId)?.takeIf { it > 0 } ?: return null
    val type = when (kind) {
        MediaKind.movie -> "movie"
        MediaKind.series, MediaKind.anime -> "tv"
        else -> return null
    }
    return TmdbTitle(id, type, title, posterUrl.takeIf(String::isNotBlank),
        bannerUrl, year?.toString().orEmpty(), description.orEmpty(), imdbId, fromAnime, tmdbId.takeIf { fromAnime },
        syncData["mal"]?.toIntOrNull())
}

internal data class TmdbSeason(val number: Int, val name: String)
internal data class TmdbEpisode(
    val number: Int,
    val name: String,
    val overview: String?,
    val still: String?,
    val airDate: String?,
    val runtime: Int?,
)

internal data class TmdbCredit(val id: Int, val name: String, val role: String?, val image: String?)
internal data class TmdbCompany(val id: Int, val name: String, val logo: String?)
internal data class TmdbTrailer(val key: String, val name: String)

internal data class TmdbDetails(
    val title: TmdbTitle,
    val releaseDate: String?,
    val rating: Double?,
    val duration: Int?,
    val certification: String?,
    val director: String?,
    val genres: List<String>,
    val seasons: List<TmdbSeason>,
    val cast: List<TmdbCredit>,
    val companies: List<TmdbCompany>,
    val trailers: List<TmdbTrailer>,
    val status: String?,
    val originalLanguage: String?,
    val tagline: String?,
    val logo: String?,
    val inlineEpisodes: List<TmdbEpisode>? = null,
    val recommendations: List<TmdbTitle> = emptyList(),
)

private val searchYear = Regex("""\b(19|20)\d{2}\b""")
private val searchSpaces = Regex("""\s+""")
private val searchLanguages = mapOf(
    "kannada" to "kn", "tamil" to "ta", "telugu" to "te", "hindi" to "hi",
    "malayalam" to "ml", "english" to "en", "korean" to "ko", "japanese" to "ja",
)

internal fun hasTmdbCatalog(apiKey: String): Boolean =
    apiKey.isNotBlank() || BuildConfig.TMDB_BACKUP_API_KEY.isNotBlank() || BuildConfig.TMDB_FALLBACK_URL.isNotBlank()

internal class TmdbService(
    context: android.content.Context,
    private val addons: AddonRepository,
    private val television: Boolean = false,
) {
    private companion object {
        @Volatile private var sharedArtworkCache: okhttp3.Cache? = null
        private fun artworkCache(context: android.content.Context): okhttp3.Cache =
            sharedArtworkCache ?: synchronized(this) {
                sharedArtworkCache ?: okhttp3.Cache(java.io.File(context.cacheDir, "catalog-artwork"), 64L * 1024 * 1024)
                    .also { sharedArtworkCache = it }
            }
    }
    private val catalogRequests = RequestCoalescer<String, String>()
    private val client = AppNetwork.builder().callTimeout(15, TimeUnit.SECONDS).build()
    private val diskArtwork = artworkCache(context)
    private val artworkClient = client.newBuilder().cache(diskArtwork).addNetworkInterceptor { chain ->
        val response = chain.proceed(chain.request())
        if (response.isSuccessful && response.header("Cache-Control") == null && response.header("Expires") == null &&
            response.header("Set-Cookie") == null && response.header("Content-Type")?.startsWith("image/") == true) {
            response.newBuilder().header("Cache-Control", "max-age=86400").build()
        } else response
    }.build()
    private class ArtworkOrigin(val url: okhttp3.HttpUrl, val headerNames: Set<String>)
    private val headerArtworkClient = client.newBuilder().cache(null).addNetworkInterceptor { chain ->
        val request = chain.request()
        val origin = request.tag(ArtworkOrigin::class.java)
        if (origin != null && (request.url.host != origin.url.host || request.url.port != origin.url.port ||
                request.url.scheme != origin.url.scheme)) {
            val redirected = request.newBuilder()
            origin.headerNames.forEach { redirected.removeHeader(it) }
            chain.proceed(redirected.build())
        } else chain.proceed(request)
    }.build()
    private data class ArtworkKey(val url: String, val size: Int, val target: ArtworkTarget?, val headers: okhttp3.Headers)
    private val imageSlots = Semaphore(4)
    private val imageRequests = RequestCoalescer<ArtworkKey, Bitmap?>()
    private val images = object : LruCache<ArtworkKey, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: ArtworkKey, value: Bitmap) = value.allocationByteCount
    }
    private val imageCacheLock = Any()
    private var imageCacheGeneration = 0

    private data class SuggestionKey(val apiKey: String, val query: String)
    private data class RecentSuggestions(val loadedAt: Long, val titles: List<String>)
    private val suggestionCache = LruCache<SuggestionKey, RecentSuggestions>(80)
    private val suggestionRequests = RequestCoalescer<SuggestionKey, List<String>>()
    private val successfulSuggestionKeys = LruCache<String, String>(4)
    private val browsedTitles = LruCache<String, String>(600)
    private val suggestionsClient = client.newBuilder().callTimeout(1_800, TimeUnit.MILLISECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private data class CatalogResponse(val until: Long, val json: String)
    private val catalogResponses = LruCache<String, CatalogResponse>(32)
    private data class ImdbLookup(val key: String, val imdb: String, val kind: String)
    private val imdbMappings = LruCache<ImdbLookup, Int>(100)

    suspend fun resolveNuvioTitle(title: TmdbTitle, apiKey: String): TmdbTitle? {
        if (title.playbackTmdbId != null) return title
        val imdb = title.imdbId?.trim()?.takeIf { it.matches(Regex("tt[0-9]+")) } ?: return null
        if (!hasTmdbCatalog(apiKey) || title.kind !in setOf("movie", "tv")) return null
        return tmdbIdForImdb(imdb, title.kind, apiKey)?.let { title.copy(mappedTmdbId = it) }
    }

    suspend fun syncedTitle(entry: SyncProgressItem, apiKey: String): TmdbTitle? {
        val kind = if (entry.kind == MediaKind.movie) "movie" else "tv"
        val id = entry.tmdbId ?: entry.imdbId?.takeIf { hasTmdbCatalog(apiKey) }
            ?.let { tmdbIdForImdb(it, kind, apiKey) } ?: return null
        return TmdbTitle(id, kind, entry.title, null, null, "", "", entry.imdbId)
    }

    private suspend fun tmdbIdForImdb(imdb: String, kind: String, apiKey: String): Int? {
        val lookup = ImdbLookup(apiKey, imdb, kind)
        return imdbMappings.get(lookup) ?: get("find/$imdb", apiKey, "en-US", extra = mapOf("external_source" to "imdb_id"))
            .objects("${kind}_results").firstNotNullOfOrNull { it.number("id")?.takeIf { id -> id > 0 } }
            ?.also { imdbMappings.put(lookup, it) }
    }

    suspend fun providerBackdrop(item: MediaItem, apiKey: String, language: String): String? {
        if (!hasTmdbCatalog(apiKey) || item.title.isBlank()) return null
        val kind = when (item.kind) {
            MediaKind.movie -> "movie"
            MediaKind.series -> "tv"
            MediaKind.anime -> if (item.episodes.isEmpty()) "movie" else "tv"
            else -> return null
        }
        val id = item.tmdbId?.takeIf { it > 0 } ?: item.imdbId
            ?.takeIf { it.matches(Regex("tt[0-9]+")) }
            ?.let { tmdbIdForImdb(it, kind, apiKey) }
        if (id != null) {
            val title = TmdbTitle(id, kind, item.title, null, null, "", item.year?.toString().orEmpty())
            return cachedDetails(title, apiKey, language)?.title?.backdrop
                ?: get("$kind/$id", apiKey, language).text("backdrop_path")
        }
        val query = metadataTitleWords(item.title).joinToString(" ")
        if (query.isBlank()) return null
        val candidates = get("search/$kind", apiKey, language, query).objects("results").mapNotNull { toTitle(it, kind) }
        return selectMetadataMatch(item.title, item.year, candidates)?.backdrop
    }

    suspend fun resolveProviderIdentity(item: MediaItem, apiKey: String, language: String): MediaItem {
        if (!hasTmdbCatalog(apiKey) || item.title.isBlank()) return item
        val validImdb = Regex("tt[0-9]+")
        val imdb = item.imdbId?.trim()?.takeIf { it.matches(validImdb) }
        val id = item.tmdbId?.takeIf { it > 0 }
        if (imdb != null && id != null) return item
        val kind = when (item.kind) {
            MediaKind.movie -> "movie"
            MediaKind.series -> "tv"
            MediaKind.anime -> if (item.episodes.isNotEmpty()) "tv" else return item
            else -> return item
        }
        if (imdb != null) {
            return tmdbIdForImdb(imdb, kind, apiKey)?.let { item.copy(tmdbId = it) } ?: item
        }
        val resolved = id ?: run {
            val query = metadataTitleWords(item.title).joinToString(" ")
            if (query.isEmpty()) return item
            val candidates = get("search/$kind", apiKey, language, query).objects("results").mapNotNull { toTitle(it, kind) }
            selectMetadataMatch(item.title, item.year, candidates)?.id ?: return item
        }
        val resolvedImdb = try {
            get("$kind/$resolved/external_ids", apiKey, language).text("imdb_id")?.takeIf { it.matches(validImdb) }
        } catch (_: IOException) {
            null
        }
        return item.copy(tmdbId = resolved, imdbId = resolvedImdb ?: item.imdbId)
    }

    fun cachedTitleSuggestions(query: String, apiKey: String): List<String>? =
        suggestionCache.get(SuggestionKey(apiKey, query.trim().lowercase(java.util.Locale.ROOT)))
            ?.takeIf { android.os.SystemClock.elapsedRealtime() - it.loadedAt < 86_400_000L }?.titles

    fun browsedTitleSuggestions(query: String): List<String> {
        val order = SearchTitleOrder(query)
        return browsedTitles.snapshot().values.map { title -> title to order.score(title) }
            .filter { (_, score) -> score > 0 }
            .sortedByDescending { (_, score) -> score }
            .take(10).map { (title, _) -> title }
    }

    suspend fun titleSuggestions(query: String, apiKey: String): List<String> {
        val term = query.trim()
        if (term.length < 2) return emptyList()
        val key = SuggestionKey(apiKey, term.lowercase(java.util.Locale.ROOT))
        return suggestionRequests.await(key) {
            val tmdb = cachedTitleSuggestions(term, apiKey) ?: loadTmdbTitleSuggestions(term, apiKey).also { names ->
                if (names.isNotEmpty()) {
                    suggestionCache.put(key, RecentSuggestions(android.os.SystemClock.elapsedRealtime(), names))
                }
            }
            tmdb.ifEmpty { addons.publicCatalogSuggestions(term) }
        }
    }

    private suspend fun loadTmdbTitleSuggestions(term: String, apiKey: String): List<String> {
        val direct = withTimeoutOrNull(2_200) { directTitleSuggestions(term, apiKey) }.orEmpty()
        if (direct.isNotEmpty()) return direct

        val fallback = BuildConfig.TMDB_FALLBACK_URL
        if (fallback.isNotBlank()) {
            try {
                val names = readTitleSuggestions(fallback.toHttpUrl(), term, null)
                if (names.isNotEmpty()) return names
            } catch (_: IOException) {
            } catch (_: JSONException) {
            }
        }
        return emptyList()
    }

    private suspend fun directTitleSuggestions(term: String, apiKey: String): List<String> {
        val direct = "https://api.themoviedb.org/3".toHttpUrl()
        val keys = buildList {
            successfulSuggestionKeys.get(apiKey)?.let(::add)
            addAll(BuildConfig.TMDB_SUGGESTION_API_KEYS.split(','))
            add(apiKey)
            add(BuildConfig.TMDB_API_KEY)
            add(BuildConfig.TMDB_BACKUP_API_KEY)
        }.filter(String::isNotBlank).distinct()
        for (key in keys) {
            try {
                // An empty response is shared catalog data, so use the alternate catalog next.
                return readTitleSuggestions(direct, term, key).also { titles ->
                    if (titles.isNotEmpty()) successfulSuggestionKeys.put(apiKey, key)
                }
            } catch (failure: CatalogHttpException) {
                if (failure.status !in setOf(401, 403, 429)) break
            } catch (_: IOException) {
                break
            } catch (_: JSONException) {
                break
            }
        }
        return emptyList()
    }

    private suspend fun readTitleSuggestions(base: okhttp3.HttpUrl, term: String, key: String?): List<String> {
        val url = base.newBuilder().addPathSegments("search/multi")
            .addQueryParameter("query", term)
            .addQueryParameter("language", "en-US")
            .addQueryParameter("include_adult", "false")
            .apply { if (key != null) addQueryParameter("api_key", key) }
            .build()
        return suggestionsClient.read(Request.Builder().url(url).build()) { response ->
            if (!response.isSuccessful) throw CatalogHttpException(response.code)
            val data = JSONObject(response.body.string())
            if (data.optJSONArray("results") == null) {
                throw JSONException("Missing search results")
            }
            data.objects("results").asSequence()
                .filterNot { it.optBoolean("adult") }
                .mapNotNull { result ->
                    when (result.text("media_type")) {
                        "movie" -> result.text("title") ?: result.text("original_title")
                        "tv" -> result.text("name") ?: result.text("original_name")
                        else -> null
                    }
                }.distinctBy(::foldForSearch).toList().rankSearchTitles(term) { it }.take(10)
        }
    }

    suspend fun titles(
        path: String,
        apiKey: String,
        language: String,
        page: Int = 1,
        extra: Map<String, String> = emptyMap(),
    ): ExplorePage<TmdbTitle> {
        val data = get(path, apiKey, language, extra = extra + ("page" to page.toString()))
        val titles = data.objects("results").mapNotNull { item ->
            val kind = when {
                path.startsWith("movie/") || path.endsWith("/movie") || path.endsWith("/movie/week") -> "movie"
                path.startsWith("tv/") || path.endsWith("/tv") || path.endsWith("/tv/week") -> "tv"
                else -> item.text("media_type").orEmpty()
            }
            toTitle(item, kind)
        }.distinctBy(TmdbTitle::key)
        titles.forEach { browsedTitles.put(foldForSearch(it.title), it.title) }
        return ExplorePage(titles, page < data.optInt("total_pages", page).coerceAtMost(500))
    }

    suspend fun search(query: String, apiKey: String, page: Int): ExplorePage<TmdbTitle> {
        val yearText = searchYear.find(query)?.value
        val withoutYear = if (yearText == null) query else query.replace(yearText, "").replace("()", "").trim()
        val originalLanguage = searchLanguages.entries.firstOrNull { (name, _) -> withoutYear.contains(name, ignoreCase = true) }
        val clean = originalLanguage?.let { withoutYear.replace(it.key, "", ignoreCase = true) } ?: withoutYear
        val term = clean.trim().ifEmpty { query }.replace(searchSpaces, " ")
        val data = get("search/multi", apiKey, "en-US", term, mapOf("page" to page.toString()))
        val now = LocalDate.now()
        val titles = data.objects("results").asSequence().flatMap { item ->
            if (item.text("media_type") == "person") {
                item.objects("known_for").asSequence().map { it to (it.text("media_type") ?: "movie") }
            } else sequenceOf(item to item.text("media_type").orEmpty())
        }.mapNotNull { (item, kind) ->
            if (kind != "movie" && kind != "tv") return@mapNotNull null
            if (originalLanguage != null && item.text("original_language") != originalLanguage.value) return@mapNotNull null
            val rawDate = item.text(if (kind == "movie") "release_date" else "first_air_date") ?: return@mapNotNull null
            val date = try { LocalDate.parse(rawDate) } catch (_: DateTimeParseException) { return@mapNotNull null }
            if (date.isAfter(now) || (yearText != null && date.year.toString() != yearText)) return@mapNotNull null
            toTitle(item, kind)
        }.distinctBy(TmdbTitle::key).toList().rankSearchTitles(term, TmdbTitle::title)
        return ExplorePage(titles, titles.isNotEmpty() && page < data.optInt("total_pages", page).coerceAtMost(500))
    }

    suspend fun genres(kind: String, apiKey: String, language: String): List<TmdbGenre> {
        val path = "genre/$kind/list"
        val localized = get(path, apiKey, language).objects("genres")
        val english = if (language == "en-US" || localized.all { it.text("name") != null }) emptyMap()
            else get(path, apiKey, "en-US").objects("genres").associate { it.number("id") to it.text("name") }
        return localized.mapNotNull { genre ->
            val id = genre.number("id") ?: return@mapNotNull null
            val name = genre.text("name") ?: english[id] ?: return@mapNotNull null
            TmdbGenre(id, name)
        }.distinctBy(TmdbGenre::id).sortedBy(TmdbGenre::name)
    }

    private val detailSnapshots = LruCache<Triple<String, String, String>, TmdbDetails>(48)

    fun cachedDetails(title: TmdbTitle, apiKey: String, language: String): TmdbDetails? =
        detailSnapshots.get(Triple(title.key, apiKey, language))

    suspend fun detailsForEpisodes(title: TmdbTitle, apiKey: String, language: String): TmdbDetails {
        cachedDetails(title, apiKey, language)?.takeIf { it.seasons.isNotEmpty() }?.let { return it }
        return parseDetails(title, get("tv/${title.id}", apiKey, language), language).also {
            detailSnapshots.put(Triple(title.key, apiKey, language), it)
        }
    }

    suspend fun recommendations(title: TmdbTitle, apiKey: String, language: String): List<TmdbTitle> =
        get("${title.kind}/${title.id}/recommendations", apiKey, language).objects("results")
            .mapNotNull { toTitle(it, it.text("media_type") ?: title.kind) }
            .filterNot { it.key == title.key }.distinctBy(TmdbTitle::key).take(24)

    private fun parseDetails(title: TmdbTitle, data: JSONObject, language: String): TmdbDetails {
        val movie = title.kind == "movie"
        val ratings = if (movie) "release_dates" else "content_ratings"
        val credits = data.optJSONObject("credits")
        val usRating = data.optJSONObject(ratings)?.objects("results")
            ?.firstOrNull { it.text("iso_3166_1") == "US" }
        val parsed = toTitle(data, title.kind) ?: title
        val english = data.optJSONObject("translations")?.objects("translations")
            ?.firstOrNull { it.text("iso_639_1") == "en" && it.text("iso_3166_1") == "US" }
            ?.optJSONObject("data")
        val localizedTitle = parsed.copy(
            title = data.text(if (movie) "title" else "name")
                ?: english?.text(if (movie) "title" else "name") ?: title.title,
            overview = data.text("overview") ?: english?.text("overview") ?: title.overview,
            imdbId = data.text("imdb_id") ?: data.optJSONObject("external_ids")?.text("imdb_id") ?: title.imdbId,
        )
        return TmdbDetails(
            title = localizedTitle,
            releaseDate = data.text(if (movie) "release_date" else "first_air_date"),
            rating = data.optDouble("vote_average").takeIf { it > 0.0 },
            duration = (if (movie) data.number("runtime") else data.optJSONArray("episode_run_time")?.optInt(0))
                ?.takeIf { it > 0 },
            certification = if (movie) usRating?.objects("release_dates")?.firstNotNullOfOrNull { it.text("certification") }
                else usRating?.text("rating"),
            director = if (movie) credits?.objects("crew")?.firstOrNull { it.text("job") == "Director" }?.text("name")
                else data.objects("created_by").mapNotNull { it.text("name") }.joinToString(", ").takeIf(String::isNotBlank),
            genres = data.objects("genres").mapNotNull { it.text("name") },
            seasons = data.seasonList(),
            cast = credits?.objects("cast").orEmpty().mapNotNull {
                TmdbCredit(it.number("id") ?: return@mapNotNull null, it.text("name") ?: return@mapNotNull null,
                    it.text("character"), it.text("profile_path"))
            }.distinctBy(TmdbCredit::id),
            companies = data.objects("production_companies").mapNotNull {
                TmdbCompany(it.number("id") ?: return@mapNotNull null, it.text("name") ?: return@mapNotNull null, it.text("logo_path"))
            }.distinctBy(TmdbCompany::id),
            trailers = data.optJSONObject("videos")?.objects("results").orEmpty().mapNotNull {
                if (it.text("site") != "YouTube" || it.text("type") !in listOf("Trailer", "Teaser")) return@mapNotNull null
                val key = it.text("key")?.takeIf { key -> key.matches(Regex("[A-Za-z0-9_-]{11}")) } ?: return@mapNotNull null
                TmdbTrailer(key, it.text("name") ?: "Trailer")
            }.distinctBy(TmdbTrailer::key),
            status = data.text("status"),
            originalLanguage = data.text("original_language")?.uppercase(java.util.Locale.ROOT),
            tagline = data.text("tagline"),
            logo = pickLogo(data, language),
            recommendations = data.optJSONObject("recommendations")?.objects("results").orEmpty()
                .mapNotNull { toTitle(it, it.text("media_type") ?: title.kind) }
                .filterNot { it.key == title.key }.distinctBy(TmdbTitle::key).take(24),
        )
    }

    private fun pickLogo(data: JSONObject, language: String): String? {
        val logos = (data.optJSONObject("images") ?: data).objects("logos")
            .filter { it.text("file_path")?.endsWith(".png") == true }
        return listOf(language.substringBefore('-'), "en", null).firstNotNullOfOrNull { code ->
            logos.firstOrNull { it.text("iso_639_1") == code }?.text("file_path")
        } ?: logos.firstOrNull()?.text("file_path")
    }

    suspend fun seasons(title: TmdbTitle, apiKey: String, language: String): List<TmdbSeason> =
        get("tv/${title.id}", apiKey, language).seasonList()

    private fun JSONObject.seasonList() = objects("seasons").mapNotNull { row ->
        val number = row.number("season_number") ?: return@mapNotNull null
        TmdbSeason(number, row.text("name") ?: "Season $number")
    }.distinctBy(TmdbSeason::number).sortedBy(TmdbSeason::number)

    suspend fun episodes(title: TmdbTitle, season: Int, apiKey: String, language: String): List<TmdbEpisode> =
        get("tv/${title.id}/season/$season", apiKey, language).objects("episodes").mapNotNull { row ->
            if (row.number("season_number")?.let { it != season } == true) return@mapNotNull null
            val number = row.number("episode_number") ?: return@mapNotNull null
            TmdbEpisode(number, row.text("name") ?: "Episode $number", row.text("overview"),
                row.text("still_path"), row.text("air_date"), row.number("runtime"))
        }.distinctBy(TmdbEpisode::number).sortedBy(TmdbEpisode::number)

    private suspend fun get(
        path: String,
        apiKey: String,
        language: String,
        query: String = "",
        extra: Map<String, String> = emptyMap(),
    ): JSONObject {
        val fallback = BuildConfig.TMDB_FALLBACK_URL
        if (!hasTmdbCatalog(apiKey)) throw IOException("TMDB is not configured")
        fun requestUrl(base: String) = "$base/".toHttpUrl().newBuilder().addPathSegments(path)
            .addQueryParameter("language", language)
            .addQueryParameter("include_adult", "false").apply {
                if (query.isNotBlank()) addQueryParameter("query", query)
                extra.forEach { (name, value) -> addQueryParameter(name, value) }
            }
        val keys = listOf(apiKey, BuildConfig.TMDB_BACKUP_API_KEY).filter(String::isNotBlank).distinct()
        val keyed = keys.map { key ->
            requestUrl("https://api.themoviedb.org/3").addQueryParameter("api_key", key).build()
        }
        val secondary = fallback.takeIf(String::isNotBlank)?.let { requestUrl(it).build() }
        val key = (keyed.firstOrNull() ?: checkNotNull(secondary)).toString()

        suspend fun readCatalog(url: okhttp3.HttpUrl): String =
            client.read(Request.Builder().url(url).build()) { response ->
                if (!response.isSuccessful) throw CatalogHttpException(response.code)
                response.body.string()
            }

        return JSONObject(catalogRequests.await(key) {
            catalogResponses.get(key)?.takeIf { android.os.SystemClock.elapsedRealtime() < it.until }?.json
                ?: run {
                    var json: String? = null
                    var lastFailure: IOException? = null
                    for (url in keyed) {
                        try {
                            json = readCatalog(url)
                            break
                        } catch (failure: IOException) {
                            lastFailure = failure
                            if ((failure as? CatalogHttpException)?.status !in setOf(401, 403, 429)) break
                        }
                    }
                    val status = (lastFailure as? CatalogHttpException)?.status
                    val response = json ?: when {
                        secondary != null && (status == null || status in setOf(401, 403, 408, 429) || status in 500..599) ->
                            readCatalog(secondary)
                        else -> throw checkNotNull(lastFailure)
                    }
                    response.also {
                        if (it.length <= 300_000) catalogResponses.put(key, CatalogResponse(android.os.SystemClock.elapsedRealtime() + 120_000, it))
                    }
                }
        })
    }

    fun artworkCacheBytes(): Int = images.size() + runCatching { diskArtwork.size().toInt() }.getOrDefault(0)
    fun clearArtworkCache() = synchronized(imageCacheLock) {
        imageCacheGeneration++
        images.evictAll()
        runCatching { diskArtwork.evictAll() }
    }

    suspend fun validateApiKey(key: String): String? {
        val url = "https://api.themoviedb.org/3/authentication".toHttpUrl().newBuilder()
            .addQueryParameter("api_key", key).build()
        return try {
            client.read(Request.Builder().url(url).build()) { response ->
                when (response.code) {
                    200 -> if (runCatching { JSONObject(response.body.string()).optBoolean("success") }.getOrDefault(false))
                        null else "TMDB returned an unexpected response. Check your connection and try again."
                    401 -> "TMDB rejected this key. Check the v3 API key and try again."
                    else -> "TMDB could not check the key (HTTP ${response.code}). Try again in a moment."
                }
            }
        } catch (_: IOException) {
            "Could not reach TMDB. Check your connection and try again."
        }
    }

    suspend fun artwork(
        path: String, wide: Boolean, hero: Boolean = false, profile: Boolean = false,
        target: ArtworkTarget? = null, providerIcon: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): Bitmap? {
        val size = when {
            profile -> if (television) "h632" else "w185"
            hero -> if (target != null && target.width <= 780) "w780" else "w1280"
            wide -> "w780"
            else -> if (television) "w780" else "w500"
        }
        val resolved = if (providerIcon) path.replace("%size%", "160").replace("%25size%25", "160", ignoreCase = true) else path
        val url = artworkUrl(resolved, size) ?: return null
        val maxDimension = when {
            providerIcon -> 160
            hero && television -> 1920
            wide -> 1280
            television -> 780
            else -> 700
        }
        val requestHeaders = okhttp3.Headers.Builder().apply {
            headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (name, value) ->
                if (!name.equals("Host", true)) runCatching { set(name, value) }
            }
        }.build()
        val hasHeaders = requestHeaders.size > 0
        val cacheKey = ArtworkKey(url, maxDimension, target, requestHeaders)
        images.get(cacheKey)?.let { return it }
        return imageRequests.await(cacheKey) {
            imageSlots.withPermit {
                images.get(cacheKey)?.let { return@withPermit it }
                val generation = synchronized(imageCacheLock) { imageCacheGeneration }
                try {
                    val builder = Request.Builder().url(url).headers(requestHeaders)
                    if (hasHeaders) builder.tag(ArtworkOrigin::class.java,
                        ArtworkOrigin(url.toHttpUrl(), requestHeaders.names()))
                    val request = builder.build()
                    val cached = if (providerIcon && !hasHeaders) {
                        val cacheOnly = okhttp3.CacheControl.Builder().onlyIfCached().maxStale(2, TimeUnit.DAYS).build()
                        readBitmap(request.newBuilder().cacheControl(cacheOnly).build(), target, maxDimension)
                    } else null
                    (cached ?: readBitmap(request, target, maxDimension,
                        if (hasHeaders) headerArtworkClient else artworkClient))?.also { bitmap ->
                        synchronized(imageCacheLock) {
                            if (generation == imageCacheGeneration) images.put(cacheKey, bitmap)
                        }
                    }
                } catch (_: IOException) { null }
            }
        }
    }

    private suspend fun readBitmap(
        request: Request, target: ArtworkTarget?, maxDimension: Int, loader: OkHttpClient = artworkClient,
    ): Bitmap? = loader.read(request) { response ->
            if (!response.isSuccessful) null
            else {
                val input = response.body.source()
                val limit = if (maxDimension == 160) 2L * 1024 * 1024 else 5L * 1024 * 1024
                if (input.request(limit + 1)) return@read null
                val bytes = input.readByteArray()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) return@read null
                options.inJustDecodeBounds = false
                options.inSampleSize = artworkSampleSize(options.outWidth, options.outHeight, target, maxDimension)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            }
        }

    private fun toTitle(json: JSONObject, kind: String): TmdbTitle? {
        if (kind !in setOf("movie", "tv") || json.optBoolean("adult")) return null
        val id = json.optInt("id")
        val title = json.optString(if (kind == "movie") "title" else "name")
        if (id <= 0 || title.isBlank()) return null
        fun image(name: String) = json.optString(name).takeIf { it.startsWith("/") }
        return TmdbTitle(id, kind, title, image("poster_path"), image("backdrop_path"),
            json.optString(if (kind == "movie") "release_date" else "first_air_date").take(4),
            json.optString("overview"), searchContentType = json.optJSONArray("genre_ids")?.let { ids ->
                if ((0 until ids.length()).any { ids.optInt(it) == 99 }) "documentary" else null
            }, rating = json.optDouble("vote_average").takeIf { it > 0.0 })
    }
}


internal fun TmdbTitle.heroSlide(logo: String? = null, genres: List<String> = emptyList()) =
    CatalogHeroSlide(title, backdrop ?: poster, listOfNotNull(year.takeIf(String::isNotBlank)) + genres, logo)
