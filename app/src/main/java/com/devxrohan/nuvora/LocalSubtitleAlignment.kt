package com.devxrohan.nuvora

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

private fun cleanCue(text: String) = text.replace(Regex("<[^>]*>|\\{[^}]*}"), "")
    .lowercase(java.util.Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** Match unique dialogue cues and accept only a consistent, well-supported offset. */
internal suspend fun alignLocalSubtitle(context: Context, url: String, timeline: SubtitleTimeline): SubtitleTimeline? =
    withContext(Dispatchers.IO) {
        val uri = Uri.parse(url)
        if (uri.scheme !in setOf("file", "content")) return@withContext null
        val unique = timeline.ordered.groupBy { cue -> cleanCue(cue.spans.joinToString(" ") { it.text }) }
            .filter { (text, cues) -> text.length >= 20 && cues.size == 1 }
            .mapValues { it.value.single().startMs }
        if (unique.size < 12) return@withContext null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) in
                    setOf("text/3gpp", "application/x-subrip", "text/plain")
            } ?: return@withContext null
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
            extractor.selectTrack(index)
            val buffer = ByteBuffer.allocate(64 * 1024)
            val offsets = mutableListOf<Long>()
            for (sample in 0 until 5000) {
                coroutineContext.ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size <= 0 || size > buffer.capacity()) break
                val bytes = ByteArray(size)
                buffer.position(0)
                buffer.get(bytes)
                val text = if (mime == "text/3gpp" && size >= 2) {
                    val length = ((bytes[0].toInt() and 255) shl 8) or (bytes[1].toInt() and 255)
                    bytes.copyOfRange(2, minOf(size, length + 2)).toString(Charsets.UTF_8)
                } else bytes.toString(Charsets.UTF_8)
                unique[cleanCue(text)]?.let { offsets += extractor.sampleTime / 1000 - it }
                if (!extractor.advance()) break
            }
            if (offsets.size < 12) return@withContext null
            val median = offsets.sorted()[offsets.size / 2]
            if (abs(median) > 120_000 || offsets.count { abs(it - median) <= 400 } < offsets.size * 0.85) return@withContext null
            SubtitleTimeline(timeline.ordered.mapNotNull {
                val start = (it.startMs + median).coerceAtLeast(0)
                val end = it.endMs + median
                if (end <= start) null else it.copy(startMs = start, endMs = end)
            })
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }
