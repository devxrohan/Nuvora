package com.devxrohan.nuvora

import android.content.Context
import android.os.StatFs
import java.io.File

internal const val CacheMiB = 1024L * 1024L
internal data class CacheStorageCapacity(val totalBytes: Long, val availableBytes: Long, val budgetMiB: Int) {
    val imageRange get() = 32..minOf(1024, budgetMiB - 128 - 64).coerceAtLeast(32)
    val videoRange get() = 128..minOf(4096, budgetMiB - 32 - 64).coerceAtLeast(128)
    val otherRange get() = 64..minOf(512, budgetMiB - 32 - 128).coerceAtLeast(64)
    fun allows(limits: AppCacheLimits) = limits.image in imageRange && limits.video in videoRange &&
        limits.other in otherRange && limits.image + limits.video + limits.other <= budgetMiB
    fun clamp(limits: AppCacheLimits): AppCacheLimits {
        val image = limits.image.coerceIn(imageRange)
        val other = limits.other.coerceIn(otherRange).coerceAtMost(budgetMiB - image - 128)
        val video = limits.video.coerceIn(videoRange).coerceAtMost(budgetMiB - image - other)
        return AppCacheLimits(image, video, other)
    }
}

private const val DefaultImageCacheMiB = 96
private const val DefaultVideoCacheMiB = 416

internal data class AppCacheLimits(val image: Int = DefaultImageCacheMiB, val video: Int = DefaultVideoCacheMiB, val other: Int = 128) {
    val media3Bytes get() = video * CacheMiB * 5 / 9
    val relayBytes get() = video * CacheMiB - media3Bytes
    val repositoryBytes get() = other * CacheMiB / 8
    val scriptBytes get() = other * CacheMiB * 3 / 4
    val subtitleBytes get() = other * CacheMiB - repositoryBytes - scriptBytes - 4 * CacheMiB

    companion object {
        fun capacity(context: Context): CacheStorageCapacity {
            val stat = StatFs(context.cacheDir.absolutePath)
            val total = stat.totalBytes
            val available = stat.availableBytes
            val budget = (minOf(total / 10L, available / 2L) / CacheMiB).coerceIn(224L, 5632L).toInt()
            return CacheStorageCapacity(total, available, budget)
        }

        private var active: AppCacheLimits? = null

        @Synchronized
        fun inUse(context: Context): AppCacheLimits = active ?: saved(context).also { active = it }

        fun saved(context: Context): AppCacheLimits = preferences(context).let { prefs ->
            capacity(context).clamp(AppCacheLimits(prefs.getInt("image", DefaultImageCacheMiB), prefs.getInt("video", DefaultVideoCacheMiB), prefs.getInt("other", 128)))
        }

        fun save(context: Context, image: Int, video: Int, other: Int) {
            require(capacity(context).allows(AppCacheLimits(image, video, other))) { "Cache limits exceed available storage." }
            preferences(context).edit().putInt("image", image).putInt("video", video).putInt("other", other).apply()
        }

        private fun preferences(context: Context) = context.applicationContext
            .getSharedPreferences("app_cache_limits", Context.MODE_PRIVATE)
    }
}

internal fun pruneTemporarySubtitles(context: Context) {
    val directory = appTempDirectory(context, AppTempBucket.Subtitles)
    val limit = AppCacheLimits.inUse(context).subtitleBytes
    val protectedAfter = System.currentTimeMillis() - 86_400_000L
    var remaining = limit
    directory.listFiles()?.asSequence()?.filter(File::isFile)?.sortedByDescending(File::lastModified)?.forEach { file ->
        if (file.lastModified() >= protectedAfter || file.length() <= remaining) remaining -= file.length()
        else file.delete()
    }
}
