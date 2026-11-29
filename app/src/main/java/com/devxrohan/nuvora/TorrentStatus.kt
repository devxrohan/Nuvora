package com.devxrohan.nuvora

import org.json.JSONObject

internal data class TorrentStatus(
    val title: String,
    val state: String,
    val downloadSpeed: Double,
    val uploadSpeed: Double,
    val seeds: Int,
    val peers: Int,
    val totalPeers: Int,
    val sizeBytes: Long,
    val bytesRead: Long,
    val loadedBytes: Long,
    val hash: String?,
    val files: List<TorrentMediaFile>,
) {
    val progress: Double
        get() = if (sizeBytes > 0L) (loadedBytes.toDouble() / sizeBytes).coerceIn(0.0, 1.0) else 0.0

    companion object {
        fun from(data: JSONObject) = TorrentStatus(
            title = data.optString("title").takeIf { it.isNotBlank() } ?: "Unknown",
            state = data.optString("stat_string").takeIf { it.isNotBlank() } ?: "Unknown",
            downloadSpeed = data.nonnegativeRate("download_speed"),
            uploadSpeed = data.nonnegativeRate("upload_speed"),
            seeds = data.optInt("connected_seeders").coerceAtLeast(0),
            peers = data.optInt("active_peers").coerceAtLeast(0),
            totalPeers = data.optInt("total_peers").coerceAtLeast(0),
            sizeBytes = data.optLong("torrent_size").coerceAtLeast(0L),
            bytesRead = data.optLong("bytes_read").coerceAtLeast(0L),
            loadedBytes = data.optLong("loaded_size").coerceAtLeast(0L),
            hash = normalizeTorrentInfoHash(data.optString("hash")),
            files = torrentMediaFiles(data.optJSONArray("file_stats")),
        )
    }
}

private fun JSONObject.nonnegativeRate(key: String): Double =
    optDouble(key, 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
