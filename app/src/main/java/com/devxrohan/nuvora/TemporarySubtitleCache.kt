package com.devxrohan.nuvora

import android.content.Context
import android.net.Uri
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ActiveTemporaryFiles {
    private val readers = mutableMapOf<String, Int>()
    private val handovers = mutableMapOf<String, Long>()

    @Synchronized
    fun handOver(file: File, until: Long) { handovers[file.absoluteFile.normalize().path] = until }

    @Synchronized
    fun retain(file: File): Closeable {
        val path = file.absoluteFile.normalize().path
        readers[path] = (readers[path] ?: 0) + 1
        handovers.remove(path)
        var closed = false
        return Closeable {
            synchronized(this) {
                if (!closed) {
                    closed = true
                    val remaining = (readers[path] ?: 1) - 1
                    if (remaining == 0) readers.remove(path) else readers[path] = remaining
                }
            }
        }
    }

    @Synchronized
    fun prune(directory: File, limit: Long, now: Long) {
        handovers.entries.removeAll { it.value <= now }
        val root = directory.canonicalFile
        val files = root.listFiles().orEmpty().filter { it.isFile && it.canonicalFile.parentFile == root }
        var used = files.sumOf(File::length)
        for (file in files.sortedBy(File::lastModified)) {
            if (used <= limit) break
            val path = file.absoluteFile.normalize().path
            if (path in readers || path in handovers) continue
            val size = file.length()
            if (file.delete()) used -= size
        }
    }
}

internal object TemporarySubtitleCache {
    private val files = ActiveTemporaryFiles()
    private val writes = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun prepare(context: Context, download: suspend () -> File?): File? = withContext(Dispatchers.IO) { writes.withLock {
        val file = download() ?: return@withLock null
        files.handOver(file, android.os.SystemClock.elapsedRealtime() + 30_000L)
        pruneFiles(context)
        cleanup.launch { delay(30_100L); prune(context) }
        file
    } }

    fun retain(context: Context, address: String?): Closeable {
        val directory = appTempDirectory(context, AppTempBucket.Subtitles).absoluteFile.normalize()
        val uri = address?.let(Uri::parse)
        val file = if (uri?.scheme == "file") uri.path?.let(::File)?.absoluteFile?.normalize() else null
        val lease = file?.takeIf { it.parentFile == directory }?.let(files::retain)
        return Closeable {
            lease?.close()
            if (lease != null) cleanup.launch { prune(context) }
        }
    }

    suspend fun prune(context: Context) = withContext(Dispatchers.IO) {
        writes.withLock { pruneFiles(context) }
    }

    private fun pruneFiles(context: Context) {
        try {
            files.prune(appTempDirectory(context, AppTempBucket.Subtitles),
                AppCacheLimits.inUse(context).subtitleBytes, android.os.SystemClock.elapsedRealtime())
        } catch (_: java.io.IOException) {
            // Retry during the next cache maintenance pass.
        } catch (_: SecurityException) {
            // A temporarily inaccessible cache must not interrupt playback.
        }
    }
}
