package com.devxrohan.nuvora

import android.util.AtomicFile
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal const val NuvioScriptLimit = 2 * 1024 * 1024

internal data class NuvioCodeKey(val repo: String, val id: String, val address: String, val version: String) {
    fun fileName(): String = "${nuvioHash(repo)}.${nuvioHash(id)}.${nuvioHash("$address\u0000$version")}.js"
}

private fun nuvioHash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

internal class NuvioCodeStore(private val directory: File, private val maxBytes: Long) {
    private val memory = LruCache<NuvioCodeKey, String>(8)
    private val files = Mutex()

    suspend fun read(key: NuvioCodeKey): String? = withContext(Dispatchers.IO) {
        files.withLock {
            memory.get(key)?.let { return@withLock it }
            val target = File(directory, key.fileName())
            try {
                AtomicFile(target).openRead().source().buffer().use { input ->
                    if (input.request(NuvioScriptLimit.toLong() + 1)) return@withLock null
                    input.readUtf8().takeIf(String::isNotBlank)?.also {
                        memory.put(key, it)
                        target.setLastModified(System.currentTimeMillis())
                    }
                }
            } catch (_: IOException) { null }
        }
    }

    suspend fun write(key: NuvioCodeKey, code: String) = withContext(Dispatchers.IO) {
        files.withLock {
            memory.put(key, code)
            if (!directory.isDirectory && !directory.mkdirs()) return@withLock
            val file = AtomicFile(File(directory, key.fileName()))
            try {
                val output = file.startWrite()
                try {
                    output.write(code.encodeToByteArray())
                    file.finishWrite(output)
                } catch (error: IOException) {
                    file.failWrite(output)
                    throw error
                }
                prune()
            } catch (_: IOException) { }
        }
    }

    suspend fun invalidate(repo: String, ids: Set<String>? = null) = withContext(Dispatchers.IO) {
        files.withLock {
            memory.snapshot().keys.filter { it.repo == repo && (ids == null || it.id in ids) }.forEach(memory::remove)
            val repoPrefix = nuvioHash(repo) + "."
            val idHashes = ids?.map(::nuvioHash)?.toSet()
            directory.listFiles().orEmpty().filter { file ->
                file.name.startsWith(repoPrefix) && (idHashes == null ||
                    file.name.removePrefix(repoPrefix).substringBefore('.') in idHashes)
            }.forEach(File::delete)
        }
    }

    private fun prune() {
        var remaining = maxBytes
        directory.listFiles().orEmpty().filter { it.extension == "js" }.sortedByDescending(File::lastModified).forEach {
            remaining -= it.length()
            if (remaining < 0) it.delete()
        }
    }
}
