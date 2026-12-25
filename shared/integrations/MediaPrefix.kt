package com.devxrohan.nuvora

import okio.BufferedSource

internal const val SourceProbeBytes = 1024L

internal enum class MediaPrefix { Hls, Dash, Html, Json, IsoMedia, Matroska, WebM, Unknown }

private val htmlStart = Regex("""^(?:<!--[\s\S]*?-->\s*)*<(?:!doctype\s+html|html|head|body)\b""")
private val dashStart = Regex("""^(?:(?:<\?xml[^>]*\?>|<!--[\s\S]*?-->)\s*)*<(?:[a-z_][\w.-]*:)?mpd\b""")
private val jsonError = Regex("""^\{\s*"(?:(?:error|message|status)(?:"|_))""")

internal fun mediaPrefix(bytes: ByteArray): MediaPrefix {
    if (isIsoMediaPrefix(bytes)) return MediaPrefix.IsoMedia
    if (bytes.size >= 4 && bytes[0] == 0x1a.toByte() && bytes[1] == 0x45.toByte() &&
        bytes[2] == 0xdf.toByte() && bytes[3] == 0xa3.toByte()) {
        val header = bytes.toString(Charsets.ISO_8859_1)
        if ("webm" in header) return MediaPrefix.WebM
        if ("matroska" in header) return MediaPrefix.Matroska
    }
    val text = bytes.decodeToString().removePrefix("\uFEFF").trimStart().lowercase(java.util.Locale.ROOT)
    return when {
        text.startsWith("#extm3u") -> MediaPrefix.Hls
        dashStart.containsMatchIn(text) -> MediaPrefix.Dash
        htmlStart.containsMatchIn(text) -> MediaPrefix.Html
        jsonError.containsMatchIn(text) -> MediaPrefix.Json
        else -> MediaPrefix.Unknown
    }
}

internal fun BufferedSource.inspectMediaPrefix(): MediaPrefix {
    val limit = SourceProbeBytes
    val preview = peek()
    preview.request(limit)
    return mediaPrefix(preview.readByteArray(minOf(preview.buffer.size, limit)))
}

internal fun MediaPrefix.blocksDirectDownload(): Boolean =
    this in setOf(MediaPrefix.Hls, MediaPrefix.Dash, MediaPrefix.Html, MediaPrefix.Json)
