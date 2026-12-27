package com.devxrohan.nuvora

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.Timeout
import okio.buffer

@androidx.annotation.OptIn(UnstableApi::class)
internal class RelayVideoCache(private val context: Context, private val headers: Map<String, String>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!canShareVideoCache(request.method, request.url.encodedPath, request.header("Range"),
                request.headers.names().associateWith { request.header(it).orEmpty() })) return chain.proceed(request)
        val cache = AdaptivePlaybackEngine.sharedVideoCache(context) ?: return chain.proceed(request)
        val key = videoCacheKey(request.url.toString(), headers)
        cachedResponse(cache, key, request, chain)?.let { return it }
        // Preserve the existing network response. Only its consumed bytes are copied into the shared cache.
        val response = chain.proceed(request)
        val length = response.body.contentLength()
        if (!cacheableRelayResponse(response.code, length, response.headers.names().associateWith { response.header(it).orEmpty() })) return response
        val hole = try { cache.startReadWriteNonBlocking(key, 0, length) } catch (_: IOException) { null }
        if (hole == null || hole.isCached) return response
        if (hole.length >= 0 && hole.length < length) {
            cache.releaseHoleSpan(hole)
            return response
        }
        val sink = CacheDataSink(cache, CacheDataSink.DEFAULT_FRAGMENT_SIZE)
        try {
            sink.open(DataSpec.Builder().setUri(Uri.parse(request.url.toString())).setKey(key)
                .setLength(length).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().apply {
                ContentMetadataMutations.setContentLength(this, length)
                set("nuvora.content-type", response.header("Content-Type") ?: "application/octet-stream")
            })
        } catch (_: IOException) {
            runCatching { sink.close() }
            cache.releaseHoleSpan(hole)
            return response
        }
        var writing = true
        fun finishCache() {
            if (!writing) return
            writing = false
            try { sink.close() } catch (_: IOException) { }
            finally { cache.releaseHoleSpan(hole) }
        }
        val original = response.body
        val source = object : ForwardingSource(original.source()) {
            private val copied = Buffer()
            private val bytes = ByteArray(8192)
            override fun read(target: Buffer, byteCount: Long): Long {
                val count = try { super.read(target, byteCount) }
                catch (error: IOException) { finishCache(); throw error }
                if (count == -1L) finishCache()
                else if (writing && count > 0) {
                    target.copyTo(copied, target.size - count, count)
                    try {
                        while (copied.size > 0) {
                            val size = copied.read(bytes, 0, minOf(bytes.size.toLong(), copied.size).toInt())
                            sink.write(bytes, 0, size)
                        }
                    } catch (_: IOException) { copied.clear(); finishCache() }
                }
                return count
            }
            override fun close() { try { super.close() } finally { finishCache() } }
        }.buffer()
        val body = object : ResponseBody() {
            override fun contentType() = original.contentType()
            override fun contentLength() = length
            override fun source() = source
        }
        return response.newBuilder().body(body).build()
    }

    private fun cachedResponse(cache: SimpleCache, key: String, request: Request, chain: Interceptor.Chain): Response? {
        val metadata = cache.getContentMetadata(key)
        val length = ContentMetadata.getContentLength(metadata)
        if (length <= 0 || !cache.isCached(key, 0, length)) return null
        val data = CacheDataSource.Factory().setCache(cache).createDataSource()
        try {
            data.open(DataSpec.Builder().setUri(Uri.parse(request.url.toString())).setKey(key).setLength(length).build())
        } catch (_: IOException) {
            runCatching { data.close() }
            return null
        }
        val source = object : Source {
            private val bytes = ByteArray(8192)
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (chain.call().isCanceled()) throw IOException("Canceled")
                if (byteCount == 0L) return 0L
                val count = data.read(bytes, 0, minOf(bytes.size.toLong(), byteCount).toInt())
                if (count == C.RESULT_END_OF_INPUT) return -1L
                sink.write(bytes, 0, count)
                return count.toLong()
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = data.close()
        }.buffer()
        val type = metadata.get("nuvora.content-type", "application/octet-stream") ?: "application/octet-stream"
        val body = object : ResponseBody() {
            override fun contentType() = type.toMediaTypeOrNull()
            override fun contentLength() = length
            override fun source() = source
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", type).header("Content-Length", length.toString())
            .header("Cache-Control", "no-store").body(body).build()
    }
}

internal fun canShareVideoCache(method: String, path: String, range: String?, headers: Map<String, String>): Boolean =
    method == "GET" && range == null && path.substringAfterLast('.').lowercase() in
        setOf("mp4", "m4v", "m4s", "m4a", "ts", "aac", "webm", "mkv", "mp3") &&
        headers.keys.none { it.equals("Authorization", true) || it.equals("Cookie", true) }

internal fun cacheableRelayResponse(code: Int, length: Long, headers: Map<String, String>): Boolean {
    fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
    val type = header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
    return code == 200 && length in 1..24 * CacheMiB && header("Set-Cookie") == null &&
        header("Content-Range") == null && header("Content-Encoding")?.equals("identity", true) != false &&
        !isMediaVerificationResponse(::header) && (type.startsWith("video/") || type.startsWith("audio/") ||
            type in setOf("application/mp4", "application/octet-stream", "binary/octet-stream"))
}
