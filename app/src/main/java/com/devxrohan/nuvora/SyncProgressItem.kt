package com.devxrohan.nuvora

import org.json.JSONObject
import java.time.Instant

internal data class SyncProgressItem(
    val tmdbId: Int?,
    val imdbId: String?,
    val title: String,
    val kind: MediaKind,
    val fraction: Double,
    val pausedAt: Long,
    val season: Int? = null,
    val episode: Int? = null,
) {
    val key get() = "$kind:${tmdbId ?: imdbId}:$season:$episode"

    fun matchesTitle(item: MediaItem): Boolean =
        (item.kind == kind || kind == MediaKind.series && item.kind == MediaKind.anime) &&
            sameTrackerIdentity(tmdbId, imdbId, item.tmdbId, item.imdbId)

    fun matchesEpisode(item: MediaItem): Boolean =
        matchesTitle(item) && (kind == MediaKind.movie || (season == item.playbackSeason && episode == item.playbackEpisode))

    fun selection(): TmdbEpisodeSelection? {
        val s = season ?: return null
        val e = episode ?: return null
        return TmdbEpisodeSelection(TmdbSeason(s, "Season $s"), TmdbEpisode(e, "Episode $e", null, null, null, null))
    }
}

internal fun parseTraktProgress(row: JSONObject): SyncProgressItem? {
    val kind = when (row.optString("type")) {
        "movie" -> MediaKind.movie
        "episode" -> MediaKind.series
        else -> return null
    }
    val media = row.optJSONObject(if (kind == MediaKind.movie) "movie" else "show") ?: return null
    val title = media.text("title") ?: return null
    val ids = media.optJSONObject("ids") ?: return null
    val tmdb = ids.number("tmdb")?.takeIf { it > 0 }
    val imdb = ids.text("imdb")?.takeIf { it.matches(Regex("tt[0-9]+")) }
    if (tmdb == null && imdb == null) return null
    val fraction = row.optDouble("progress").takeIf { it.isFinite() && it > 0 && it < 100 }?.div(100) ?: return null
    val pausedAt = row.text("paused_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
    val part = row.optJSONObject("episode")
    val season = part?.number("season")?.takeIf { it >= 0 }
    val episode = part?.number("number")?.takeIf { it > 0 }
    if (kind == MediaKind.series && (season == null || episode == null)) return null
    return SyncProgressItem(tmdb, imdb, title, kind, fraction, pausedAt, season, episode)
}

internal fun List<SyncProgressItem>.visibleSyncedProgress(history: List<HistoryItem>): List<SyncProgressItem> =
    sortedByDescending(SyncProgressItem::pausedAt).distinctBy(SyncProgressItem::key)
        .filterNot { remote -> history.any { it.timestamp >= remote.pausedAt && remote.matchesTitle(it.item) } }
        .take(24)
