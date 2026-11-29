package com.devxrohan.nuvora

import android.os.SystemClock
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal enum class SkipType(val label: String) {
    Intro("Skip intro"), Outro("Skip credits"), Recap("Skip recap"), Unknown("Skip"),
}
internal data class SkipSegment(val start: Double, val end: Double, val type: SkipType)

internal fun sanitizeSegments(raw: List<SkipSegment>, duration: Double?): List<SkipSegment> =
    raw.mapNotNull { segment ->
        if (!segment.start.isFinite() || !segment.end.isFinite() || segment.type == SkipType.Unknown) return@mapNotNull null
        val start = minOf(segment.start, segment.end).coerceAtLeast(0.0)
        val limit = duration?.takeIf { it > 0 } ?: Double.POSITIVE_INFINITY
        val end = maxOf(segment.start, segment.end).coerceAtMost(limit)
        if (end - start < 1.0) null else SkipSegment(start, end, segment.type)
    }.sortedBy(SkipSegment::start)

internal fun segmentAt(segments: List<SkipSegment>, positionMs: Long): SkipSegment? {
    val seconds = positionMs / 1000.0
    return segments.firstOrNull { seconds >= it.start && seconds < it.end }
}

internal object SkipServices {
    private data class Cached(val expires: Long, val segments: List<SkipSegment>)
    private val cache = LruCache<String, Cached>(500)
    private val animeEpisodeIds = LruCache<Pair<String, Int>, Map<Int, String>>(64)
    private val animeIdRequests = RequestCoalescer<Pair<String, Int>, Map<Int, String>>()
    private val client = AppNetwork.builder().callTimeout(8, TimeUnit.SECONDS).build()
    @Volatile private var introRateUntil = 0L

    suspend fun forEpisode(item: MediaItem, introDbEnabled: Boolean, animeSkipClient: String): List<SkipSegment> {
        val episode = item.playbackEpisode?.takeIf { it > 0 } ?: return emptyList()
        val season = item.playbackSeason?.coerceAtLeast(1) ?: 1
        val anilist = sequenceOf("anilist", "anilistId", "anilist_id")
            .mapNotNull { item.syncData[it]?.toIntOrNull()?.takeIf { id -> id > 0 } }.firstOrNull()
        val anime = animeSkip(animeSkipClient, anilist, episode, item.duration?.times(60.0))
        if (anime.isNotEmpty()) return anime
        return if (introDbEnabled) introDb(item.imdbId, season, episode) else emptyList()
    }

    private suspend fun introDb(imdb: String?, season: Int, episode: Int): List<SkipSegment> {
        if (imdb == null || !imdb.matches(Regex("tt[0-9]+"))) return emptyList()
        if (SystemClock.elapsedRealtime() < introRateUntil) return emptyList()
        return cached("intro:$imdb:$season:$episode") {
            val url = "https://api.introdb.app/segments".toHttpUrl().newBuilder()
                .addQueryParameter("imdb_id", imdb)
                .addQueryParameter("season", season.toString())
                .addQueryParameter("episode", episode.toString()).build()
            client.read(Request.Builder().url(url).build()) { response ->
                if (response.code == 429) {
                    val seconds = response.header("Retry-After")?.trim()?.toLongOrNull()?.takeIf { it >= 0 } ?: 60
                    introRateUntil = SystemClock.elapsedRealtime() + seconds.coerceAtMost(300) * 1000
                }
                if (!response.isSuccessful) return@read emptyList()
                val json = JSONObject(response.body.string())
                listOf("intro" to SkipType.Intro, "recap" to SkipType.Recap, "outro" to SkipType.Outro).mapNotNull { (key, type) ->
                    json.optJSONObject(key)?.let { SkipSegment(it.optDouble("start_sec"), it.optDouble("end_sec"), type) }
                }
            }
        }
    }

    private suspend fun animeSkip(clientId: String, anilist: Int?, episode: Int, duration: Double?): List<SkipSegment> {
        if (clientId.isBlank() || anilist == null || anilist <= 0) return emptyList()
        return cached("anime:$clientId:$anilist:$episode:$duration") {
            val key = clientId to anilist
            val IDs = animeIdRequests.await(key) {
                animeEpisodeIds.get(key) ?: run {
                    val show = query(clientId, """query { findShowsByExternalId(service: ANILIST, serviceId: "$anilist") { id } }""")
                        ?.objects("findShowsByExternalId")?.firstOrNull()?.text("id") ?: return@await emptyMap()
                    val mapped = query(clientId, """query { findEpisodesByShowId(showId: ${JSONObject.quote(show)}) { id number } }""")
                        ?.objects("findEpisodesByShowId").orEmpty().mapNotNull { row ->
                            val number = row.optString("number").toDoubleOrNull()?.takeIf { it > 0 && it == it.toInt().toDouble() }
                            val id = row.text("id")
                            if (number != null && id != null) number.toInt() to id else null
                        }.toMap()
                    if (mapped.isNotEmpty()) animeEpisodeIds.put(key, mapped)
                    mapped
                }
            }
            val episodeId = IDs[episode] ?: return@cached emptyList()
            val timestamps = query(clientId, """query { findTimestampsByEpisodeId(episodeId: ${JSONObject.quote(episodeId)}) { at type { name } } }""")
                ?.objects("findTimestampsByEpisodeId").orEmpty().filter { it.optDouble("at").isFinite() }.sortedBy { it.optDouble("at") }
            timestamps.mapIndexedNotNull { index, point ->
                val type = when (point.optJSONObject("type")?.text("name")?.lowercase()) {
                    "intro", "new intro", "mixed intro" -> SkipType.Intro
                    "credits", "ending", "new credits", "mixed credits" -> SkipType.Outro
                    "preview", "recap" -> SkipType.Recap
                    else -> return@mapIndexedNotNull null
                }
                val start = point.optDouble("at")
                val end = timestamps.getOrNull(index + 1)?.optDouble("at") ?: duration ?: (start + 85.0)
                SkipSegment(start, end, type)
            }
        }
    }

    private suspend fun cached(key: String, work: suspend () -> List<SkipSegment>): List<SkipSegment> {
        val now = SystemClock.elapsedRealtime()
        cache.get(key)?.takeIf { it.expires > now }?.let { return it.segments }
        val data = try { sanitizeSegments(work(), null) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
        cache.put(key, Cached(now + 3_600_000, data))
        return data
    }

    private suspend fun query(clientId: String, graph: String): JSONObject? {
        val payload = JSONObject().put("query", graph).toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("https://api.anime-skip.com/graphql").header("X-Client-ID", clientId).post(payload).build()
        return client.read(request) { response ->
            if (!response.isSuccessful) null else JSONObject(response.body.string()).optJSONObject("data")
        }
    }
}
