package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private const val PrimaryProfile = 1

internal fun MediaItem.cloudId(): String? =
    (syncData["nuvoraCloudLibraryId"] ?: syncData["nuvoraCloudProgress"])?.takeIf { it.matches(Regex("(?:imdb:)?tt[0-9]+|(?:tmdb:)?[0-9]+")) }
        ?: imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) } ?: tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" }

internal fun MediaItem.cloudType(): String = if (kind == MediaKind.movie) "movie" else "series"

private fun JSONObject.contentKey() = text("content_id")?.let { id ->
    (if (text("content_type") == "movie") "movie" else "series") to id
}

private fun profileArgs(profile: Int = PrimaryProfile) = JSONObject().put("p_profile_id", profile)

private fun JSONArray.entries(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

internal data class NuvioProgressSync(val read: Int = 0, val shown: Int = 0, val enabled: Boolean = true)

private fun JSONObject.watchedAt(): Long {
    val value = optLong("last_watched")
    return when (value) {
        in 1L..9_999_999_999L -> value * 1_000
        in 10_000_000_000L..Long.MAX_VALUE -> value
        else -> text("last_watched")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
    }
}

private val CloudEpisodeKey = Regex("""(?:_s(\d+)e(\d+)|:(\d+):(\d+))$""", RegexOption.IGNORE_CASE)

private fun JSONObject.episodeNumbers(): Pair<Int, Int>? {
    val parsed = CloudEpisodeKey.find(text("progress_key").orEmpty())
        ?: CloudEpisodeKey.find(text("video_id").orEmpty())
    val numbers = parsed?.groupValues?.drop(1)?.mapNotNull(String::toIntOrNull).orEmpty()
    val season = number("season")?.takeIf { it >= 0 } ?: numbers.getOrNull(0)
    val episode = number("episode")?.takeIf { it > 0 } ?: numbers.getOrNull(1)
    return if (season != null && episode != null && episode > 0) season to episode else null
}

private fun JSONObject.hasResumePosition(): Boolean {
    val position = optLong("position")
    val duration = optLong("duration")
    return position > 0 && (duration <= 0 || position.toDouble() / duration < .95)
}

internal suspend fun syncNuvioViewingData(
    context: Context, account: NuvioCloudAccount, library: LibraryRepository, history: HistoryRepository,
    catalog: TmdbService, apiKey: String, syncHistory: Boolean = true, manual: Boolean = false,
): NuvioProgressSync = NuvioCloudAccount.viewingSyncRequests.withLock {
        syncNuvioViewingDataLocked(context, account, library, history, catalog, apiKey, syncHistory, manual)
}

private suspend fun syncNuvioViewingDataLocked(
    context: Context, account: NuvioCloudAccount, library: LibraryRepository, history: HistoryRepository,
    catalog: TmdbService, apiKey: String, syncHistory: Boolean, manual: Boolean,
): NuvioProgressSync {
    val accountId = account.accountId() ?: return NuvioProgressSync(enabled = syncHistory)
    val state = context.getSharedPreferences("nuvio_viewing_sync_$accountId", Context.MODE_PRIVATE)
    val localLibrary = library.items.value
    val localHistory = history.items.value
    val known = (localLibrary + localHistory.map { it.parentItem() }).mapNotNull { item ->
        item.cloudId()?.let { (item.cloudType() to it) to item }
    }.toMap().toMutableMap()
    val syncProgress = syncHistory || history.pendingCloudRemovals(accountId).isNotEmpty()
    suspend fun pullProgress(profile: Int) = account.readSync("sync_pull_watch_progress",
        profileArgs(profile).put("p_limit", 150)).entries()
    val remoteRows = if (syncProgress) pullProgress(PrimaryProfile) else emptyList()
    val now = System.currentTimeMillis()
    val fallback = if (syncHistory && remoteRows.none { it.hasResumePosition() } &&
        (manual || now - state.getLong("profile_probe", 0) >= 15 * 60_000L)) {
        val profiles = tmdbLookup { account.readSync("sync_pull_profiles", JSONObject()).entries() }.orEmpty()
        val alternatives = profiles.mapNotNull { profile ->
            profile.number("profile_index")?.takeIf { it > PrimaryProfile && !profile.optBoolean("pin_enabled") }
        }.distinct().take(6)
        val populated = mutableListOf<List<JSONObject>>()
        for (profile in alternatives) {
            if (account.accountId() != accountId) return NuvioProgressSync()
            val results = tmdbLookup { pullProgress(profile) }.orEmpty()
            if (results.any { it.hasResumePosition() }) populated += results
            if (populated.size > 1) break
        }
        state.edit().putLong("profile_probe", now).apply()
        populated.singleOrNull().orEmpty()
    } else emptyList()
    val progressToImport = fallback.ifEmpty { remoteRows }
    val libraryReply = tmdbLookup {
        account.readSync("sync_pull_library", profileArgs().put("p_limit", 250).put("p_offset", 0)).entries()
    }
    val remoteLibrary = libraryReply.orEmpty()
    val origin = state.getString("origin_client_id", null)
        ?: ("nuvora-" + java.util.UUID.randomUUID().toString().replace("-", "")).also {
            state.edit().putString("origin_client_id", it).apply()
        }
    fun encode(key: Pair<String, String>) = key.first + ":" + key.second

    suspend fun media(key: Pair<String, String>, fields: JSONObject? = null): MediaItem? {
        known[key]?.let { return it }
        val id = key.second
        val kind = if (key.first == "movie") "movie" else "tv"
        val imdb = id.removePrefix("imdb:").takeIf { it.matches(Regex("tt[0-9]+")) }
        val tmdb = id.removePrefix("tmdb:").toIntOrNull()?.takeIf { it > 0 }
            ?: imdb?.takeIf { hasTmdbCatalog(apiKey) }?.let { tmdbLookup { catalog.tmdbIdForImdb(it, kind, apiKey) } }
        val fromRow = fields?.takeIf { tmdb != null && it.text("name") != null }?.let {
            TmdbTitle(checkNotNull(tmdb), kind, it.optString("name"), it.text("poster"), it.text("background"),
                it.text("release_info").orEmpty().take(4), it.text("description").orEmpty(), imdb).toMediaItem()
        }
        val details = if (fromRow == null) tmdb?.let { tmdbLookup { catalog.cloudCatalogTitle(it, kind, apiKey) } } else null
        val item = fromRow ?: details?.let { it.copy(imdbId = imdb ?: it.imdbId).toMediaItem() }
            ?: imdb?.let { tmdbLookup { catalog.cloudImdbMetadata(it, key.first) } }
        if (item != null) known[key] = item
        return item
    }

    suspend fun syncWatchlist() {
        val remoteKeys = remoteLibrary.mapNotNull { it.contentKey() }.toSet()
        val previousKeys = state.getStringSet("library_seen", null).orEmpty()
        val localKeys = localLibrary.mapNotNull { row -> row.cloudId()?.let { (row.cloudType() to it) } }.toSet()
        val libraryRemovals = library.pendingCloudRemovals(accountId)
        if (account.accountId() != accountId) return
        for (batch in libraryRemovals.entries.chunked(100)) {
            if (account.accountId() != accountId) return
            val deleted = tmdbLookup {
                val keys = batch.map { (key, _) ->
                    JSONObject().put("content_type", key.substringBefore(':')).put("content_id", key.substringAfter(':'))
                }
                account.writeSync("sync_delete_library_items", profileArgs().put("p_keys", JSONArray(keys))
                    .put("p_origin_client_id", origin))
                true
            }
            if (deleted == true) library.acknowledgeCloudRemovals(accountId, batch.associate { it.toPair() })
        }

        val copied = mutableSetOf<String>()
        for (row in remoteLibrary) {
            val key = row.contentKey() ?: continue
            val encoded = encode(key)
            if (encoded in libraryRemovals) continue
            if (key in localKeys || encoded in previousKeys) { copied += encoded; continue }
            val item = tmdbLookup { media(key, row) } ?: continue
            val syncedItem = item.copy(syncData = item.syncData + ("nuvoraCloudLibraryId" to key.second))
            if (library.importSyncedBookmark(syncedItem, accountId)) copied += encoded
        }
        val currentRemovals = library.pendingCloudRemovals(accountId)
        val localAdds = library.items.value.mapNotNull { item ->
            val id = item.cloudId() ?: return@mapNotNull null
            val key = item.cloudType() to id
            if (key in remoteKeys || encode(key) in previousKeys || encode(key) in libraryRemovals ||
                encode(key) in currentRemovals) return@mapNotNull null
            key to JSONObject().put("content_id", id).put("content_type", key.first).put("name", item.title)
                .put("poster", item.posterUrl.takeIf { it.startsWith("/") || it.startsWith("https://image.tmdb.org/") })
                .put("poster_shape", "POSTER").put("release_info", item.year?.toString()).put("added_at", System.currentTimeMillis())
        }.take(100)
        if (libraryReply != null && localAdds.isNotEmpty() && account.accountId() == accountId) {
            val pushed = tmdbLookup {
                account.writeSync("sync_push_library_items", profileArgs().put("p_items", JSONArray(localAdds.map { it.second }))
                    .put("p_origin_client_id", origin))
                true
            }
            if (pushed == true) copied += localAdds.map { encode(it.first) }
        }
        if (copied.isNotEmpty() || libraryRemovals.isNotEmpty())
            state.edit().putStringSet("library_seen", (previousKeys + copied) - libraryRemovals.keys).apply()

    }
    if (!syncProgress) {
        syncWatchlist()
        return NuvioProgressSync(enabled = syncHistory)
    }
    val removals = history.pendingCloudRemovals(accountId)
    val removedRows = remoteRows.filter { row ->
        val key = row.contentKey() ?: return@filter false
        removals[encode(key)]?.let { row.watchedAt() <= it } == true
    }
    val progressKeys = removedRows.mapNotNull { row ->
        row.text("progress_key") ?: row.contentKey()?.let { key ->
            if (key.first == "movie") key.second else {
                val (season, episode) = row.episodeNumbers() ?: return@let null
                "${key.second}_s${season}e$episode"
            }
        }
    }.distinct()
    if (account.accountId() != accountId) return NuvioProgressSync()
    for (batch in progressKeys.chunked(100)) {
        account.writeSync("sync_delete_watch_progress", profileArgs().put("p_keys", JSONArray(batch)).put("p_origin_client_id", origin))
    }
    if (remoteRows.size < 150 && removedRows.all { it.text("progress_key") != null || it.contentKey()?.first == "movie" ||
            it.number("season") != null && it.number("episode") != null }) {
        history.acknowledgeCloudRemovals(accountId, removals)
    }
    if (!syncHistory) {
        syncWatchlist()
        return NuvioProgressSync(enabled = false)
    }
    val remoteProgress = remoteRows.filterNot { it in removedRows }.groupBy { row -> row.contentKey() }
    val importProgress = progressToImport.filterNot { it in removedRows }.groupBy { it.contentKey() }
    var shown = 0
    var resumableRows = 0
    var dismissedRows = 0
    var unresolvedRows = 0
    val localProgress = localHistory.mapNotNull { entry -> entry.item.cloudId()?.let { (entry.item.cloudType() to it) to entry } }.toMap()
    for ((key, entries) in importProgress) {
        if (key == null) continue
        val row = entries.maxByOrNull { it.watchedAt() } ?: continue
        val timestamp = row.watchedAt()
        val position = row.optLong("position")
        val duration = row.optLong("duration")
        if (!row.hasResumePosition()) continue
        resumableRows++
        if (!history.acceptsSyncedProgress(key.first, key.second, timestamp, manual)) {
            dismissedRows++
            continue
        }
        if (timestamp <= (localProgress[key]?.timestamp ?: 0L)) {
            if (localProgress[key]?.position?.let { it > 0 } == true) shown++
            continue
        }
        val metadata = remoteLibrary.firstOrNull { it.contentKey() == key } ?: row
        val item = tmdbLookup { media(key, metadata) } ?: run {
            unresolvedRows++
            null
        } ?: continue
        val syncedItem = (item.toTmdbTitle()?.toMediaItem() ?: item).let { canonical ->
            val attributes = canonical.syncData + ("nuvoraCloudProgress" to key.second)
            canonical.copy(syncData = if (fallback.isEmpty()) attributes - "nuvoraCloudReadOnly"
                else attributes + ("nuvoraCloudReadOnly" to "true"))
        }
        val numbers = row.episodeNumbers()
        if (key.first == "series" && numbers == null) continue
        val season = numbers?.first
        val episode = numbers?.second
        val selection = if (key.first == "series" && season != null && episode != null) {
            catalogSourceEpisode(TmdbSeason(season, "Season $season"), TmdbEpisode(episode, "", null, null, null, null))
                .let { it.copy(url = row.text("video_id") ?: it.url) }
        } else null
        if (account.accountId() != accountId) return NuvioProgressSync(progressToImport.size, shown)
        val target = selection?.let { episodeMediaItem(syncedItem, it) } ?: syncedItem
        if (history.importSyncedProgress(HistoryItem(target, position, duration,
            lastEpisodeUrl = target.url.takeIf { selection != null }, resumeEpisodeToken = selection?.url,
            season = season, episode = episode, timestamp = timestamp), item.url, key.first, key.second, manual)) shown++
    }
    val pushes = localProgress.mapNotNull { (key, entry) ->
        if (entry.item.syncData["nuvoraCloudReadOnly"] == "true") return@mapNotNull null
        if (!history.acceptsSyncedProgress(key.first, key.second, entry.timestamp)) return@mapNotNull null
        val cloud = remoteProgress[key].orEmpty().maxOfOrNull { it.watchedAt() } ?: 0L
        val remoteLimit = remoteProgress.values.sumOf { it.size } >= 150
        if (cloud >= entry.timestamp || entry.duration <= 0 || entry.position <= 0 || cloud == 0L && remoteLimit) return@mapNotNull null
        val season = entry.season ?: entry.item.playbackSeason
        val episode = entry.episode ?: entry.item.playbackEpisode
        if (key.first == "series" && (season == null || episode == null)) return@mapNotNull null
        val progressKey = if (key.first == "movie") key.second else "${key.second}_s${season}e$episode"
        JSONObject().put("content_id", key.second).put("content_type", key.first).put("progress_key", progressKey)
            .put("video_id", if (key.first == "movie") key.second else "${key.second}:$season:$episode")
            .put("position", entry.position).put("duration", entry.duration).put("last_watched", entry.timestamp)
            .put("season", season).put("episode", episode)
    }.take(100)
    if (pushes.isNotEmpty() && fallback.isEmpty()) tmdbLookup {
        account.writeSync("sync_push_watch_progress", profileArgs().put("p_entries", JSONArray(pushes)).put("p_origin_client_id", origin))
    }

    syncWatchlist()

    val watched = tmdbLookup { account.readSync("sync_pull_watched_items",
        profileArgs().put("p_page", 0).put("p_page_size", 150)).entries() }.orEmpty()
    for (row in watched) {
        val key = row.contentKey() ?: continue
        val season = row.number("season")
        val episode = row.number("episode")
        if (season == null || episode == null) continue
        val item = known[key] ?: continue
        val token = MediaEpisode("", "${item.url}:S${season}E$episode", season, episode, null, null,
            emptyMap(), null, null, null, null, DubStatus.none, null, emptyList())
        if (!history.episodeWatchState(episodeMediaItem(item, token), token).watched) {
            history.setEpisodeWatched(episodeMediaItem(item, token), token, true)
        }
    }
    if (BuildConfig.DEBUG && manual) {
        android.util.Log.d("NuvoraCloudSync", "Progress rows=${progressToImport.size}, resumable=$resumableRows, dismissed=$dismissedRows, unresolved=$unresolvedRows, visible=$shown")
    }
    return NuvioProgressSync(progressToImport.size, shown)
}
