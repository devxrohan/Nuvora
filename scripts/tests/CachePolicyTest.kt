package com.devxrohan.nuvora

import java.nio.file.Files
import java.io.File
import org.json.JSONObject

fun main() {
    val root = Files.createTempDirectory("nuvora-subtitle-cache-test-").toFile()
    val directory = File(root, "subtitles").apply { mkdir() }
    fun subtitle(name: String) = File(directory, name).apply { writeBytes(ByteArray(60)); setLastModified(System.currentTimeMillis()) }
    val active = subtitle("active.srt")
    val unused = subtitle("unused.srt")
    val outside = File(root, "outside.srt").apply { writeText("keep") }
    val files = ActiveTemporaryFiles()
    val first = files.retain(active)
    val second = files.retain(active)
    files.prune(directory, 70, 0)
    check(active.exists() && !unused.exists() && outside.exists())
    first.close(); first.close()
    files.prune(directory, 0, 0)
    check(active.exists())
    second.close()
    files.prune(directory, 0, 0)
    check(!active.exists())
    val pending = subtitle("pending.srt")
    files.handOver(pending, 30_000)
    files.prune(directory, 0, 29_999)
    check(pending.exists())
    files.prune(directory, 0, 30_001)
    check(!pending.exists() && outside.exists())
    check(torrentMemoryBudget(128 * CacheMiB) == 32 * CacheMiB)
    check(torrentMemoryBudget(416 * CacheMiB) == 64 * CacheMiB)
    val settings = JSONObject().put("CacheSize", 1024 * CacheMiB).put("UseDisk", true)
        .put("TorrentsSavePath", "/old-path").put("RemoveCacheOnDrop", true).put("DisableDHT", false)
    check(applyTorrentCachePolicy(settings, 128 * CacheMiB))
    check(!settings.getBoolean("UseDisk") && settings.getLong("CacheSize") == 32 * CacheMiB)
    check(settings.getString("TorrentsSavePath").isEmpty() && !settings.getBoolean("DisableDHT"))
    check(!applyTorrentCachePolicy(settings, 128 * CacheMiB))
    check(canShareVideoCache("GET", "/segment.ts", null, emptyMap()))
    check(!canShareVideoCache("GET", "/playlist.m3u8", null, emptyMap()))
    check(!canShareVideoCache("GET", "/segment.ts", "bytes=1-", emptyMap()))
    check(!canShareVideoCache("GET", "/segment.ts", null, mapOf("Cookie" to "private")))
    check(!canShareVideoCache("GET", "/segment.ts", null, mapOf("Authorization" to "private")))
    check(!canShareVideoCache("HEAD", "/segment.ts", null, emptyMap()))
    check(root.canonicalFile.parentFile == File(System.getProperty("java.io.tmpdir")).canonicalFile)
    directory.delete(); outside.delete(); root.delete()
    println("PASS: active subtitles protected, unused recent files evicted, handoff expires, torrent RAM bounded, private/range/manifest requests bypass shared cache")
}
