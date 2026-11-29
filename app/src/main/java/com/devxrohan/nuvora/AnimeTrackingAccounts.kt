package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class AnimeTracker(val label: String) { AniList("AniList"), Mal("MyAnimeList") }

internal fun MediaItem.animeProgress(tracker: AnimeTracker): AnimeProgress? {
    val keys = if (tracker == AnimeTracker.AniList) listOf("anilist", "anilistId", "anilist_id") else listOf("mal", "malId", "mal_id", "myanimelist")
    val id = syncData.entries.asSequence().filter { (key, _) -> keys.any { key.equals(it, true) } }
        .mapNotNull { (_, value) -> value.toIntOrNull()?.takeIf { it > 0 } }.distinct().toList().singleOrNull() ?: return null
    if (kind == MediaKind.movie) return AnimeProgress(id, null, true)
    if (kind !in setOf(MediaKind.anime, MediaKind.series) || playbackSeason != null && playbackSeason != 1) return null
    val episode = playbackEpisode?.takeIf { it > 0 } ?: return null
    return AnimeProgress(id, episode, false)
}

internal class AnimeTrackingAccounts(private val secure: TrackerTokenStore) {
    private val client = AppNetwork.builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(9, TimeUnit.SECONDS).build()
    private val accountChanges = Mutex()
    private val writes = Mutex()
    private val connected = MutableStateFlow(AnimeTracker.entries.filter { credentials(it) != null }.toSet())
    val sessions = connected.asStateFlow()

    fun clientId(tracker: AnimeTracker): String = savedClientId(credentials(tracker)?.text("client_id"), when (tracker) {
        AnimeTracker.AniList -> BuildConfig.ANILIST_CLIENT_ID
        AnimeTracker.Mal -> BuildConfig.MAL_CLIENT_ID
    })

    suspend fun connectAniList(clientId: String, pin: String) {
        val token = pin.trim().takeIf { it.length in 20..4096 && it.none(Char::isWhitespace) }
            ?: throw IOException("Enter the access token shown by AniList")
        val viewer = aniList(token, "query { Viewer { id } }")?.optJSONObject("Viewer")
        if ((viewer?.optInt("id") ?: 0) <= 0) throw IOException("AniList could not validate this token")
        store(AnimeTracker.AniList, JSONObject().put("access_token", token).put("client_id", clientId))
    }

    suspend fun connectMal(attempt: MalAuthorization, address: String, secret: String) {
        val code = attempt.code(address) ?: throw IOException("MyAnimeList returned an invalid sign-in response")
        val body = FormBody.Builder().add("grant_type", "authorization_code").add("client_id", attempt.clientId)
            .add("code", code).add("code_verifier", attempt.verifier).add("redirect_uri", malRedirect)
        if (secret.isNotBlank()) body.add("client_secret", secret)
        val token = malToken(body.build()) ?: throw IOException("MyAnimeList declined the token exchange")
        store(AnimeTracker.Mal, token.put("client_id", attempt.clientId).put("client_secret", secret))
    }

    suspend fun disconnect(tracker: AnimeTracker) = accountChanges.withLock { storeLocked(tracker, null) }

    suspend fun markWatched(item: MediaItem) {
        writes.withLock {
            for (tracker in connected.value) {
                val progress = item.animeProgress(tracker) ?: continue
                try {
                    when (tracker) {
                        AnimeTracker.AniList -> updateAniList(progress)
                        AnimeTracker.Mal -> updateMal(progress)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: IOException) { /* The device's playback history remains available. */ }
            }
        }
    }

    private suspend fun updateAniList(progress: AnimeProgress) {
        val token = credentials(AnimeTracker.AniList)?.text("access_token") ?: return
        val variables = JSONObject().put("id", progress.id)
        val media = aniList(token, "query (\$id: Int) { Media(id: \$id, type: ANIME) { episodes format mediaListEntry { progress status } } }", variables)
            ?.optJSONObject("Media") ?: return
        if (progress.movie && media.text("format") != "MOVIE") return
        val entry = media.optJSONObject("mediaListEntry")
        val watched = entry?.optInt("progress") ?: 0
        val limit = media.optInt("episodes")
        val episode = nextAnimeProgress(progress, watched, limit, entry?.text("status") == "COMPLETED") ?: return
        variables.put("progress", episode)
        val status = if (progress.movie) "COMPLETED" else if (entry == null) "CURRENT" else null
        if (status != null) variables.put("status", status)
        if (credentials(AnimeTracker.AniList)?.text("access_token") != token) return
        aniList(token, "mutation (\$id: Int, \$progress: Int, \$status: MediaListStatus) { SaveMediaListEntry(mediaId: \$id, progress: \$progress, status: \$status) { id } }", variables)
    }

    private suspend fun updateMal(progress: AnimeProgress) {
        val initial = credentials(AnimeTracker.Mal) ?: return
        var access = initial.text("access_token") ?: return
        val url = "https://api.myanimelist.net/v2/anime/" + progress.id
        val info = Request.Builder().url(url + "?fields=media_type,num_episodes,my_list_status")
        var reply = read(info.header("Authorization", "Bearer " + access).build())
        if (reply.first == 401) {
            access = refreshMal(initial) ?: return
            reply = read(info.header("Authorization", "Bearer " + access).build())
        }
        if (reply.first !in 200..299) return
        val body = reply.second ?: return
        if (progress.movie && body.text("media_type") != "movie") return
        val entry = body.optJSONObject("my_list_status")
        val limit = body.optInt("num_episodes")
        val watched = entry?.optInt("num_episodes_watched") ?: 0
        val episode = nextAnimeProgress(progress, watched, limit, entry?.text("status") == "completed") ?: return
        val fields = FormBody.Builder().add("num_watched_episodes", episode.toString())
        if (progress.movie) fields.add("status", "completed") else if (entry == null) fields.add("status", "watching")
        if (credentials(AnimeTracker.Mal)?.text("access_token") != access) return
        read(Request.Builder().url(url + "/my_list_status").header("Authorization", "Bearer " + access)
            .patch(fields.build()).build())
    }

    private suspend fun refreshMal(initial: JSONObject): String? = accountChanges.withLock {
        val active = credentials(AnimeTracker.Mal) ?: return@withLock null
        if (active.text("access_token") != initial.text("access_token")) return@withLock null
        val refresh = active.text("refresh_token") ?: return@withLock null
        val clientId = active.text("client_id") ?: return@withLock null
        val secret = active.text("client_secret").orEmpty()
        val body = FormBody.Builder().add("grant_type", "refresh_token").add("client_id", clientId)
            .add("refresh_token", refresh)
        if (secret.isNotBlank()) body.add("client_secret", secret)
        val token = malToken(body.build()) ?: return@withLock null
        if (token.text("refresh_token") == null) token.put("refresh_token", refresh)
        storeLocked(AnimeTracker.Mal, token.put("client_id", clientId).put("client_secret", secret))
        token.text("access_token")
    }

    private suspend fun aniList(token: String, query: String, arguments: JSONObject? = null): JSONObject? {
        val body = JSONObject().put("query", query).put("variables", arguments)
        val (code, reply) = read(Request.Builder().url("https://graphql.anilist.co")
            .header("Authorization", "Bearer " + token)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build())
        return reply?.takeIf { code in 200..299 && it.optJSONArray("errors")?.length().let { count -> count == null || count == 0 } }
            ?.optJSONObject("data")
    }

    private suspend fun malToken(body: FormBody): JSONObject? {
        val (code, reply) = read(Request.Builder().url("https://myanimelist.net/v1/oauth2/token").post(body).build())
        return reply?.takeIf { code in 200..299 && tokenLooksUsable(it.text("access_token")) }
    }

    private suspend fun read(request: Request): Pair<Int, JSONObject?> = client.read(request) { response ->
        if (!response.isSuccessful) return@read response.code to null
        val source = response.body.source()
        source.request(262145)
        if (source.buffer.size > 262144) throw IOException("Tracking response was too large")
        response.code to runCatching { JSONObject(source.readUtf8()) }.getOrNull()
    }

    private fun credentials(tracker: AnimeTracker): JSONObject? =
        secure.read("anime_token_" + tracker.name)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private suspend fun store(tracker: AnimeTracker, value: JSONObject) = accountChanges.withLock { storeLocked(tracker, value) }

    private suspend fun storeLocked(tracker: AnimeTracker, value: JSONObject?) = withContext(Dispatchers.IO) {
        secure.write("anime_token_" + tracker.name, value?.toString())
        connected.value = if (value == null) connected.value - tracker else connected.value + tracker
    }
}

private fun tokenLooksUsable(value: String?): Boolean =
    value != null && value.length in 1..4096 && value.none(Char::isWhitespace)
