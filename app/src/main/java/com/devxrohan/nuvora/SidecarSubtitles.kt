package com.devxrohan.nuvora

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class SidecarTrack(
    val url: String,
    val label: String,
    val language: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val fromSource: Boolean = false,
)

private const val FILE_LIMIT = 4 * 1024 * 1024
private const val SEGMENT_LIMIT = 256 * 1024
private const val MAX_SEGMENTS = 3000
private const val MAX_CUES = 20000
private val subtitleClient = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

private data class SubtitleBytes(val bytes: ByteArray, val address: HttpUrl? = null)

private suspend fun fetchSubtitle(context: Context, url: String, headers: Map<String, String>, limit: Int): SubtitleBytes? {
    return try {
        val address = url.toHttpUrlOrNull()
        if (address != null) {
            val request = Request.Builder().url(address).apply {
                externalRequestHeaders(headers).forEach { (name, value) -> header(name, value) }
            }.build()
            subtitleClient.read(request) { response ->
                if (!response.isSuccessful) return@read null
                val stream = response.body.source()
                if (stream.request(limit.toLong() + 1)) return@read null
                SubtitleBytes(stream.readByteArray(), response.request.url)
            }
        } else {
            val uri = Uri.parse(url)
            if (uri.scheme !in listOf("file", "content")) return null
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    if (out.size() + count > limit) return null
                    out.write(chunk, 0, count)
                }
                SubtitleBytes(out.toByteArray())
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal suspend fun loadSidecar(
    context: Context,
    track: SidecarTrack,
    encoding: String,
    positionMs: Long,
    onProgress: suspend (SubtitleTimeline) -> Unit,
): SubtitleTimeline? = withContext(Dispatchers.IO) {
    val source = fetchSubtitle(context, track.url, track.headers, FILE_LIMIT) ?: return@withContext null
    val text = decodeSubtitleBytes(source.bytes, encoding)
    if (!text.trimStart().startsWith("#EXTM3U")) {
        return@withContext parseSubtitleCues(text).takeIf { it.isNotEmpty() }?.let(::SubtitleTimeline)
    }

    val base = source.address ?: return@withContext null
    val origin = track.url.toHttpUrlOrNull() ?: return@withContext null
    val segments = subtitleSegments(text, base)
    if (segments.isEmpty()) return@withContext null
    val cues = LinkedHashSet<SubtitleCue>()
    var reference: TimestampMap? = null
    suspend fun fetch(segment: SubtitleSegment): String? {
        val headers = if (segment.url.host == origin.host && segment.url.scheme == origin.scheme && segment.url.port == origin.port) {
            track.headers
        } else {
            track.headers.filterKeys { it.equals("Referer", true) || it.equals("User-Agent", true) }
        }
        return fetchSubtitle(context, segment.url.toString(), headers, SEGMENT_LIMIT)?.let { decodeSubtitleBytes(it.bytes, encoding) }
    }
    fun join(segment: SubtitleSegment, body: String) {
        val map = timestampMap(body)
        if (reference == null && map != null) reference = map
        val start = reference
        val parsed = parseSubtitleCues(body)
        val shift = if (map != null && start != null) map.offsetFrom(start)
            else if (parsed.firstOrNull()?.startMs?.let { it < segment.startMs } == true) segment.startMs
            else 0L
        for (cue in parsed) {
            if (cues.size >= MAX_CUES) break
            cues += cue.copy(startMs = cue.startMs + shift, endMs = cue.endMs + shift)
        }
    }

    fetch(segments.first())?.let { join(segments.first(), it) }
    if (cues.isNotEmpty()) onProgress(SubtitleTimeline(cues.toList()))
    val at = segments.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(1)
    val order = (at until segments.size) + (at - 1 downTo 1)
    var lastProgress = android.os.SystemClock.elapsedRealtime()
    for (batch in order.chunked(4)) {
        if (cues.size >= MAX_CUES) break
        val loaded = coroutineScope {
            batch.map { index -> async { fetch(segments[index]) } }.awaitAll()
        }
        batch.zip(loaded).forEach { (index, text) -> if (text != null) join(segments[index], text) }
        val now = android.os.SystemClock.elapsedRealtime()
        if (cues.isNotEmpty() && now - lastProgress >= 500) {
            onProgress(SubtitleTimeline(cues.toList()))
            lastProgress = now
        }
    }
    cues.takeIf { it.isNotEmpty() }?.let { SubtitleTimeline(it.toList()) }
}

private data class SubtitleSegment(val url: HttpUrl, val startMs: Long)

private fun subtitleSegments(playlist: String, base: HttpUrl): List<SubtitleSegment> {
    var startMs = 0L
    var duration: Long? = null
    var defaultDuration = 0L
    val segments = mutableListOf<SubtitleSegment>()
    fun milliseconds(seconds: String): Long =
        seconds.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..86_400.0 }?.times(1000)?.toLong() ?: 0L
    for (raw in playlist.lineSequence()) {
        val line = raw.trim()
        when {
            line.startsWith("#EXT-X-STREAM-INF:") -> return emptyList()
            line.startsWith("#EXTINF:") -> duration = milliseconds(line.substringAfter(':').substringBefore(','))
            line.startsWith("#EXT-X-TARGETDURATION:") -> defaultDuration = milliseconds(line.substringAfter(':'))
            line.isNotEmpty() && !line.startsWith('#') -> {
                base.resolve(line)?.let { segments += SubtitleSegment(it, startMs) }
                startMs += duration ?: defaultDuration
                duration = null
                if (segments.size >= MAX_SEGMENTS) break
            }
        }
    }
    return segments
}

private data class TimestampMap(val mpegTicks: Long, val localMs: Long) {
    fun offsetFrom(other: TimestampMap): Long {
        val wrap = 1L shl 33
        var ticks = mpegTicks - other.mpegTicks
        if (ticks > wrap / 2) ticks -= wrap
        if (ticks < -wrap / 2) ticks += wrap
        return ticks / 90 - (localMs - other.localMs)
    }
}

private val timestampPair = Regex("""(?:^|,)\s*(LOCAL|MPEGTS):([^,]+)""", RegexOption.IGNORE_CASE)
private fun timestampMap(body: String): TimestampMap? {
    val line = body.lineSequence().map(String::trim).firstOrNull { it.startsWith("X-TIMESTAMP-MAP=") } ?: return null
    val fields = timestampPair.findAll(line.substringAfter('=')).associate { it.groupValues[1].uppercase() to it.groupValues[2].trim() }
    val ticks = fields["MPEGTS"]?.toLongOrNull()?.takeIf { it in 0 until (1L shl 33) } ?: return null
    return TimestampMap(ticks, subtitleTimestamp(fields["LOCAL"].orEmpty()) ?: 0L)
}
