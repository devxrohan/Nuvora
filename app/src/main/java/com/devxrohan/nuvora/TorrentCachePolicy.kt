package com.devxrohan.nuvora

import org.json.JSONObject

internal fun torrentMemoryBudget(videoBytes: Long): Long =
    (videoBytes / 4).coerceIn(16 * CacheMiB, 64 * CacheMiB)

internal fun applyTorrentCachePolicy(settings: JSONObject, videoBytes: Long): Boolean {
    val maximum = torrentMemoryBudget(videoBytes)
    val current = settings.optLong("CacheSize", 64 * CacheMiB)
    val capacity = current.coerceIn(16 * CacheMiB, maximum)
    val changed = current != capacity || settings.optBoolean("UseDisk") ||
        settings.optString("TorrentsSavePath").isNotEmpty() || settings.optBoolean("RemoveCacheOnDrop")
    if (changed) settings.put("CacheSize", capacity).put("UseDisk", false)
        .put("TorrentsSavePath", "").put("RemoveCacheOnDrop", false)
    return changed
}
