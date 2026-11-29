package com.devxrohan.nuvora

import org.json.JSONArray
import org.json.JSONObject

internal fun MediaItem.trackingIds() = JSONObject()
    .put("tmdb", tmdbId?.takeIf { it > 0 })
    .put("imdb", imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) })

internal fun MediaItem.trackingTargetValid(): Boolean =
    standardTrackingTargetValid() || AnimeTracker.entries.any { animeProgress(it) != null }

internal fun MediaItem.standardTrackingTargetValid(): Boolean =
    (kind == MediaKind.movie || (kind in setOf(MediaKind.series, MediaKind.anime) &&
        playbackSeason != null && playbackSeason >= 0 && playbackEpisode != null && playbackEpisode > 0)) &&
        (trackingIds().length() > 0 || simklTrackingId() != null)

private fun MediaItem.simklTrackingId(): Long? = syncData["simkl"]?.toLongOrNull()?.takeIf { it > 0 }

internal fun MediaItem.simklPayload(watching: Boolean = false): JSONObject {
    val simklId = simklTrackingId()
    val ids = if (simklId != null) JSONObject().put("simkl", simklId) else trackingIds()
    val target = JSONObject().put("ids", ids)
    if (watching) {
        target.put("to", "watching")
    } else if (kind != MediaKind.movie) {
        target.put("episodes", JSONArray().put(JSONObject().put("season", playbackSeason).put("number", playbackEpisode)))
    }
    return JSONObject().put(if (kind == MediaKind.movie) "movies" else "shows", JSONArray().put(target))
}
