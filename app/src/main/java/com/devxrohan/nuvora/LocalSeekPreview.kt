package com.devxrohan.nuvora

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

@Composable
internal fun LocalSeekPreview(stream: StreamResult, position: Long, modifier: Modifier = Modifier, allowRemote: Boolean = false) {
    val url = stream.url
    val remoteUrl = remember(stream, allowRemote) {
        if (!allowRemote || stream.appLocalMedia) null
        else runCatching { downloadAddress(stream) }.getOrNull()?.takeIf {
            it.isHttps && it.encodedPath.endsWith(".mp4", ignoreCase = true)
        }
    }
    val context = LocalContext.current
    val bucket = position / 5_000L
    val frame by produceState<Bitmap?>(null, stream, bucket, remoteUrl) {
        delay(if (remoteUrl != null) 350 else 180)
        if (android.os.Build.VERSION.SDK_INT < 27) return@produceState
        val uri = Uri.parse(url)
        if (remoteUrl == null && uri.scheme !in setOf("content", "file")) return@produceState
        value = withContext(previewDispatcher) {
            val retriever = MediaMetadataRetriever()
            val source = remoteUrl?.let { PreviewRangeSource(it, stream) }
            try {
                if (source != null) retriever.setDataSource(source)
                else retriever.setDataSource(context, uri)
                retriever.getScaledFrameAtTime(bucket * 5_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
                source?.close()
            }
        }
    }
    frame?.let { bitmap ->
        Image(bitmap.asImageBitmap(), "Seek preview", modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(6.dp)))
    }
}

private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)
private val previewClient by lazy {
    AppNetwork.builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(900, TimeUnit.MILLISECONDS).build()
}

/** Read a small amount of a direct video for a preview, and stop if the server ignores Range. */
private class PreviewRangeSource(private val url: HttpUrl, stream: StreamResult) : MediaDataSource() {
    private val headers = validDownloadHeaders(stream)
    private val deadline = SystemClock.elapsedRealtime() + 2_500L
    private var budget = 2 * 1024 * 1024
    private var remainingRequests = 12
    private var size = -1L
    private var blockStart = -1L
    private var block = ByteArray(0)
    private var closed = false

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (this.size >= 0 && position >= this.size) return -1
        if (position < blockStart || position - blockStart !in 0L until block.size.toLong()) {
            readBlock(position)
        }
        val start = (position - blockStart).toInt()
        val count = minOf(size, block.size - start)
        if (count <= 0) return -1
        block.copyInto(buffer, offset, start, start + count)
        return count
    }

    @Synchronized
    override fun getSize(): Long {
        if (size < 0L) readBlock(0)
        return size
    }

    @Synchronized
    override fun close() {
        closed = true
        block = ByteArray(0)
    }

    private fun readBlock(position: Long) {
        if (closed || position < 0 || budget <= 0 || remainingRequests-- <= 0 ||
            SystemClock.elapsedRealtime() >= deadline) throw IOException("Preview read limit reached")
        val limit = minOf(budget, 192 * 1024)
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.header("Range", "bytes=$position-${position + limit - 1}")
            .header("Accept-Encoding", "identity").build()
        previewClient.newCall(request).execute().use { response ->
            val range = contentRange.matchEntire(response.header("Content-Range").orEmpty())
            val start = range?.groupValues?.get(1)?.toLongOrNull()
            val end = range?.groupValues?.get(2)?.toLongOrNull()
            val total = range?.groupValues?.get(3)?.toLongOrNull()
            if (response.code != 206 || start != position || end == null || total == null ||
                end < position || end >= total || end - position >= limit ||
                (size >= 0L && size != total)) throw IOException("Preview byte range unavailable")
            val count = (end - position + 1).toInt()
            val source = response.body.source()
            block = source.readByteArray(count.toLong())
            blockStart = position
            size = total
            budget -= count
        }
    }

    companion object {
        private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    }
}
