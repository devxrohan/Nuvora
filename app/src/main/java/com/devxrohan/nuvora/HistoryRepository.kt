package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal data class HistoryItem(
    val item: MediaItem,
    val position: Long,
    val duration: Long,
    val lastStreamUrl: String? = null,
    val lastEpisodeUrl: String? = null,
    val resumeEpisodeToken: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val episodePosterUrl: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val stream: StreamResult? = null,
    val detailParentUrl: String? = null,
    val episodePosterHeaders: Map<String, String> = emptyMap(),
) {
    val progress get() = if (duration > 0) position.toDouble() / duration else 0.0

    fun json() = item.json().put("position", position).put("duration", duration)
        .put("lastStreamUrl", lastStreamUrl.takeIf { stream?.isUnencrypted() != false }).put("lastEpisodeUrl", lastEpisodeUrl)
        .put("resumeEpisodeToken", resumeEpisodeToken)
        .put("season", season).put("episode", episode).put("episodeTitle", episodeTitle)
        .put("episodePosterUrl", episodePosterUrl).put("timestamp", timestamp).put("detailParentUrl", detailParentUrl)
        .put("episodePosterHeaders", JSONObject(episodePosterHeaders))
        .put("stream", stream?.takeIf { it.isUnencrypted() && it.linkDetails["personalServer"] != "true" }?.json()).put("appLocalMedia", stream?.appLocalMedia == true)

    companion object {
        fun from(json: JSONObject) = HistoryItem(
            item = MediaItem.from(json),
            position = json.optLong("position"),
            duration = json.optLong("duration"),
            lastStreamUrl = json.text("lastStreamUrl"),
            lastEpisodeUrl = json.text("lastEpisodeUrl"),
            resumeEpisodeToken = json.text("resumeEpisodeToken"),
            season = json.number("season"),
            episode = json.number("episode"),
            episodeTitle = json.text("episodeTitle"),
            episodePosterUrl = json.text("episodePosterUrl"),
            episodePosterHeaders = json.stringMap("episodePosterHeaders"),
            detailParentUrl = json.text("detailParentUrl"),
            timestamp = json.optLong("timestamp"),
            stream = json.optJSONObject("stream")?.let(StreamResult::from)?.takeIf { it.url.isNotBlank() }
                ?.copy(appLocalMedia = json.optBoolean("appLocalMedia")),
        )
    }
}

private fun HistoryItem.usesAddonShelfGrouping(): Boolean =
    item.source != "cloudstream" && (playbackDiscovery() ?: item.source) in setOf("nuvio", "stremio")

private fun HistoryItem.shelfKeys(): Set<String> = buildSet {
    add("parent:${item.parentPlaybackUrl}")
    if (!usesAddonShelfGrouping()) return@buildSet
    val type = when (item.kind) {
        MediaKind.movie -> "movie"
        MediaKind.series, MediaKind.anime -> "series"
        else -> return@buildSet
    }
    item.imdbId?.takeIf { it.startsWith("tt") }?.let { add("$type:imdb:$it") }
    item.tmdbId?.takeIf { it > 0 }?.let { add("$type:tmdb:$it") }
}

private fun HistoryItem.withShelfMetadata(other: HistoryItem): HistoryItem {
    if (!usesAddonShelfGrouping() || !other.usesAddonShelfGrouping()) return this
    val discovery = playbackDiscovery() ?: other.playbackDiscovery().takeIf { stream == null }
    return copy(item = item.copy(
        imdbId = item.imdbId ?: other.item.imdbId,
        tmdbId = item.tmdbId ?: other.item.tmdbId,
        syncData = if (discovery == null) item.syncData else item.syncData + ("nuvoraDiscovery" to discovery),
    ))
}

internal class HistoryRepository(context: Context) {
    private val history = context.getSharedPreferences("history", Context.MODE_PRIVATE)
    private val dismissals = context.getSharedPreferences("history_dismissals", Context.MODE_PRIVATE)
    private val cloudRemovals = context.getSharedPreferences("history_cloud_removals", Context.MODE_PRIVATE)
    private val account = NuvioCloudAccount(context.applicationContext)
    private val removalRevision = MutableStateFlow(0L)
    val cloudRemovalChanges = removalRevision.asStateFlow()
    private val episodes = context.getSharedPreferences("episode_progress", Context.MODE_PRIVATE)
    private val watchOverrides = context.getSharedPreferences("episode_watch_overrides_v1", Context.MODE_PRIVATE)
    private val watchUpdates = MutableStateFlow(0L)
    val episodeWatchUpdates = watchUpdates.asStateFlow()
    private val entries = MutableStateFlow(read())
    val items = entries.asStateFlow()

    private fun HistoryItem.syncDismissalKeys(): Set<String> = buildSet {
        val kind = if (item.kind == MediaKind.movie) "movie" else "series"
        item.syncData["nuvoraCloudProgress"]?.let { add("$kind:$it") }
        item.imdbId?.takeIf { it.startsWith("tt") }?.let { add("$kind:$it") }
        item.tmdbId?.takeIf { it > 0 }?.let { add("$kind:tmdb:$it") }
    }

    private fun queueCloudRemoval(rows: List<HistoryItem>, removedAt: Long) {
        val accountId = account.accountId() ?: return
        val keys = rows.filterNot { it.item.syncData["nuvoraCloudReadOnly"] == "true" }.flatMap { it.syncDismissalKeys() }.distinct()
        if (keys.isEmpty()) return
        cloudRemovals.edit().apply {
            keys.forEach { putLong("$accountId:$it", removedAt) }
        }.apply()
        removalRevision.value++
    }

    @Synchronized
    fun pendingCloudRemovals(accountId: String): Map<String, Long> =
        cloudRemovals.all.mapNotNull { (key, value) ->
            if (!key.startsWith("$accountId:") || value !is Long) null
            else key.removePrefix("$accountId:") to value
        }.toMap()

    @Synchronized
    fun acknowledgeCloudRemovals(accountId: String, processed: Map<String, Long>) {
        cloudRemovals.edit().apply {
            processed.forEach { (key, timestamp) ->
                val stored = "$accountId:$key"
                if (cloudRemovals.getLong(stored, 0L) == timestamp) remove(stored)
            }
        }.apply()
    }

    @Synchronized
    fun acceptsSyncedProgress(kind: String, id: String, timestamp: Long, manual: Boolean = false): Boolean =
        timestamp > maxOf(if (manual) 0L else dismissals.getLong("all", 0L), dismissals.getLong("$kind:$id", 0L))

    @Synchronized
    fun importSyncedProgress(entry: HistoryItem, parentUrl: String, kind: String, id: String, manual: Boolean = false): Boolean {
        if (!acceptsSyncedProgress(kind, id, entry.timestamp, manual) ||
            entry.syncDismissalKeys().any { entry.timestamp <= dismissals.getLong(it, 0L) }) return false
        val newest = entries.value.filter { stored -> stored.shelfKeys().any(entry.shelfKeys()::contains) ||
            stored.syncDismissalKeys().any(entry.syncDismissalKeys()::contains) }.maxOfOrNull(HistoryItem::timestamp) ?: 0L
        if (entry.timestamp <= newest) return false
        saveProgress(entry, parentUrl)
        return true
    }

    @Synchronized
    fun saveProgress(entry: HistoryItem, episodeProgressParentUrl: String? = null) {
        val alias = if (episodeProgressParentUrl != null && entry.season != null && entry.episode != null) {
            "$episodeProgressParentUrl:S${entry.season}E${entry.episode}"
        } else null
        require(entry.item.url.isNotBlank())
        val key = entry.item.parentPlaybackUrl
        val previous = entries.value.firstOrNull { previous -> previous.shelfKeys().any(entry.shelfKeys()::contains) }
        if (previous != null && previous.item.url == entry.item.url && previous.position == entry.position && previous.duration == entry.duration &&
            previous.lastEpisodeUrl == entry.lastEpisodeUrl && previous.stream == entry.stream &&
            (alias == null || episodes.contains(alias))) return
        val enriched = if (previous != null) entry.withShelfMetadata(previous) else entry
        val syncId = previous?.item?.syncData?.get("nuvoraCloudProgress")
        val inherited = if (syncId != null && "nuvoraCloudProgress" !in enriched.item.syncData) {
            val original = previous?.item?.syncData.orEmpty()
            original.filterKeys { it == "nuvoraCloudProgress" || it == "nuvoraCloudReadOnly" }
        } else emptyMap()
        val media = if (inherited.isEmpty()) enriched.item else enriched.item.copy(syncData = enriched.item.syncData + inherited)
        val saved = enriched.copy(item = media, detailParentUrl = episodeProgressParentUrl ?: previous?.detailParentUrl)
        val encoded = saved.json().toString()
        history.edit().putString(key, encoded).apply()
        val episodeUrl = entry.lastEpisodeUrl?.takeIf(String::isNotBlank)
        if (episodeUrl != null || alias != null) {
            episodes.edit().apply {
                episodeUrl?.let { putString(it, encoded) }
                if (alias != null && alias != episodeUrl) putString(alias, encoded)
            }.apply()
        }
        entries.value = collapseShelf(listOf(saved) + entries.value)
    }

    @Synchronized
    fun advanceToNextEpisode(item: MediaItem, next: MediaEpisode) {
        val target = episodeMediaItem(item, next).copy(
            episodes = emptyList(), streams = emptyList(), recommendations = emptyList(),
        )
        val previous = progressFor(target)
        val entry = HistoryItem(
            item = target,
            position = previous?.position ?: 0L,
            duration = previous?.duration ?: 0L,
            lastEpisodeUrl = target.url,
            resumeEpisodeToken = next.url,
            season = next.season,
            episode = next.episode,
            episodeTitle = next.name,
            episodePosterUrl = next.posterUrl,
            episodePosterHeaders = next.headers,
            detailParentUrl = entries.value.firstOrNull { it.item.parentPlaybackUrl == target.parentPlaybackUrl }?.detailParentUrl,
        )
        // Point the shelf at the next episode without replacing its own saved progress.
        history.edit().putString(target.parentPlaybackUrl, entry.json().toString()).apply()
        entries.value = collapseShelf(listOf(entry) + entries.value)
    }

    fun resumeFor(item: MediaItem): Long? = progressFor(item)?.position?.coerceAtLeast(0)

    fun detailEpisodeHistory(parentUrls: List<String>, season: Int, episode: Int): HistoryItem? =
        parentUrls.mapNotNull { parent -> decode(episodes.getString("$parent:S${season}E${episode}", null)) }
            .maxByOrNull(HistoryItem::timestamp)

    fun progressFor(item: MediaItem): HistoryItem? {
        val episode = if (item.playbackEpisode != null) decode(episodes.getString(item.url, null)) else null
        val recent = entries.value.firstOrNull { it.item.url == item.url }
        val legacy = if (recent == null) decode(history.getString(item.url, null)) else null
        return episode ?: recent ?: legacy ?: unnumberedProviderProgress(item)
    }

    private fun unnumberedProviderProgress(item: MediaItem): HistoryItem? {
        if (item.source != "cloudstream" || (item.playbackEpisode ?: 0) <= 0 || item.episodes.isEmpty()) return null
        val parent = item.parentPlaybackUrl
        val oldProgress = decode(episodes.getString("$parent:S${item.playbackSeason}E0", null))
        val latest = entries.value.firstOrNull { it.item.parentPlaybackUrl == parent }
        return listOfNotNull(oldProgress, latest).filter { entry ->
            if (entry.episode != 0 || entry.resumeEpisodeToken.isNullOrBlank()) false
            else entry.resumeEpisode(item.episodes)?.let {
                it.episode == item.playbackEpisode && it.season == item.playbackSeason
            } == true
        }.maxByOrNull(HistoryItem::timestamp)
    }

    fun episodeWatchState(item: MediaItem, episode: MediaEpisode? = null): EpisodeWatchState {
        val key = watchKey(item, episode)
        val entry = progressFor(item)
        val progress = entry?.progress?.coerceIn(0.0, 1.0) ?: 0.0
        val watched = if (watchOverrides.contains(key)) watchOverrides.getBoolean(key, false)
            else progress >= EPISODE_WATCHED_FRACTION
        return EpisodeWatchState(watched, progress.toFloat(), entry?.duration ?: 0L)
    }

    @Synchronized
    fun setEpisodeWatched(item: MediaItem, episode: MediaEpisode?, watched: Boolean) {
        val key = watchKey(item, episode)
        if (watchOverrides.contains(key) && watchOverrides.getBoolean(key, false) == watched) return
        watchOverrides.edit().putBoolean(key, watched).apply()
        watchUpdates.value++
    }

    private fun watchKey(item: MediaItem, episode: MediaEpisode?) = episodeWatchKey(
        item.parentPlaybackUrl, episode?.season ?: item.playbackSeason, episode?.episode ?: item.playbackEpisode,
        item.url, episode?.dubStatus ?: DubStatus.none,
    )

    @Synchronized
    fun remove(url: String) {
        val group = entries.value.firstOrNull { it.item.url == url }?.shelfKeys() ?: setOf("parent:$url")
        val removedAt = System.currentTimeMillis()
        val removed = entries.value.filter { it.shelfKeys().any(group::contains) }
        queueCloudRemoval(removed, removedAt)
        dismissals.edit().apply { removed.flatMap { it.syncDismissalKeys() }.distinct().forEach { putLong(it, removedAt) } }.apply()
        val latest = history.edit()
        val progress = episodes.edit()
        history.all.forEach { (key, raw) ->
            if ("parent:$key" in group || decode(raw)?.shelfKeys()?.any(group::contains) == true) latest.remove(key)
        }
        episodes.all.forEach { (key, raw) ->
            if (decode(raw)?.shelfKeys()?.any(group::contains) == true) progress.remove(key)
        }
        latest.apply()
        progress.apply()
        entries.value = entries.value.filterNot { it.shelfKeys().any(group::contains) }
    }

    @Synchronized
    fun clearProgress() {
        val removedAt = System.currentTimeMillis()
        queueCloudRemoval(entries.value, removedAt)
        dismissals.edit().apply {
            putLong("all", removedAt)
            entries.value.flatMap { it.syncDismissalKeys() }.distinct().forEach { putLong(it, removedAt) }
        }.apply()
        history.edit().clear().apply()
        episodes.edit().clear().apply()
        watchUpdates.value++
        entries.value = emptyList()
    }

    @Synchronized
    fun clear() {
        watchOverrides.edit().clear().apply()
        clearProgress()
    }

    private fun decode(raw: Any?): HistoryItem? = (raw as? String)
        ?.let { runCatching { HistoryItem.from(JSONObject(it)) }.getOrNull() }

    private fun collapseShelf(rows: List<HistoryItem>): List<HistoryItem> {
        val keys = mutableMapOf<String, Int>()
        val shelf = mutableListOf<HistoryItem?>()
        for (entry in rows) {
            val entryKeys = entry.shelfKeys()
            val matches = entryKeys.mapNotNull(keys::get).distinct().sorted()
            val index = matches.firstOrNull() ?: shelf.size
            if (index == shelf.size) shelf.add(entry)
            else {
                var merged = checkNotNull(shelf[index]).withShelfMetadata(entry)
                for (duplicate in matches.drop(1)) {
                    merged = merged.withShelfMetadata(checkNotNull(shelf[duplicate]))
                    shelf[duplicate] = null
                    keys.replaceAll { _, previous -> if (previous == duplicate) index else previous }
                }
                shelf[index] = merged
            }
            entryKeys.forEach { keys[it] = index }
        }
        return shelf.filterNotNull()
    }

    private fun read(): List<HistoryItem> = collapseShelf(
        history.all.values.mapNotNull(::decode).sortedByDescending(HistoryItem::timestamp),
    )
}
