package com.devxrohan.nuvora

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.FileProvider
import java.io.File

internal enum class ExternalPlayer(val id: String, val label: String, val packageName: String) {
    Vlc("vlc", "VLC", "org.videolan.vlc"),
    Mx("mx_player", "MX Player", "com.mxtech.videoplayer.ad"),
    MxPro("mx_player_pro", "MX Player Pro", "com.mxtech.videoplayer.pro"),
    Just("just_player", "Just Player", "com.brouken.player"),
    Mpv("mpv_android", "mpv (Android)", "is.xyz.mpv"),
    MpvEx("mpvex", "mpvEx", "app.marlboroadvance.mpvex"),
    WebVideoCast("web_video_cast", "Web Video Cast", "com.instantbits.cast.webvideo"),
    WebVideoCastPremium("web_video_cast_premium", "Web Video Cast (Premium)", "com.instantbits.cast.webvideo.premium");

    companion object {
        fun fromId(id: String?): ExternalPlayer? = entries.firstOrNull { it.id == id }
    }
}

class PlaybackFileProvider : FileProvider()

private val networkSchemes = setOf("http", "https", "rtsp", "rtmp", "mms", "udp", "rtp")
private val headerName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

internal enum class ExternalLaunchResult { Opened, AppUnavailable, SourceUnavailable }

internal fun externalRequestHeaders(headers: Map<String, String>): Map<String, String> =
    headers.filter { (name, value) ->
        headerName.matches(name) && value.isNotBlank() &&
            value.none { it == '\r' || it == '\n' || it == '\u0000' }
    }

internal fun openExternalPlayer(context: Context, player: ExternalPlayer, launch: PlaybackLaunch): ExternalLaunchResult {
    val stream = launch.stream
    if (!stream.isUnencrypted()) return ExternalLaunchResult.SourceUnavailable
    val uri = try {
        externalPlaybackUri(context, stream)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SecurityException) {
        null
    } ?: return ExternalLaunchResult.SourceUnavailable

    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/*")
        setPackage(player.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (uri.scheme == "content") {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Video", uri)
        }
        if (launch.item.title.isNotBlank()) {
            putExtra("title", launch.item.title)
            putExtra(Intent.EXTRA_TITLE, launch.item.title)
        }
        if (uri.scheme in networkSchemes) {
            val headers = externalRequestHeaders(stream.headers)
            if (headers.isNotEmpty()) {
                val bundle = Bundle()
                val lines = headers.map { (name, value) ->
                    bundle.putString(name, value)
                    "$name: $value"
                }
                putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)
                putExtra("headers", lines.joinToString(separator = "\r\n", postfix = "\r\n"))
                putExtra("android.media.intent.extra.HTTP_HEADERS_ARRAY", lines.toTypedArray())
            }
        }
    }
    return try {
        context.startActivity(intent)
        ExternalLaunchResult.Opened
    } catch (_: ActivityNotFoundException) {
        ExternalLaunchResult.AppUnavailable
    } catch (_: SecurityException) {
        ExternalLaunchResult.AppUnavailable
    }
}

private fun externalPlaybackUri(context: Context, stream: StreamResult): Uri? {
    val address = stream.url.trim()
    if (address.isEmpty() || isTorrentAddress(address)) return null
    val uri = Uri.parse(if (address.startsWith("//")) "https:$address" else address).normalizeScheme()
    return when (uri.scheme) {
        in networkSchemes -> uri.takeIf { !it.host.isNullOrBlank() }
        "content" -> uri.takeIf { stream.appLocalMedia && !it.authority.isNullOrBlank() }
        "file", null -> {
            if (!stream.appLocalMedia) return null
            val path = uri.path?.takeIf { it.startsWith('/') } ?: return null
            val file = File(path).takeIf(File::isFile) ?: return null
            FileProvider.getUriForFile(context, "${context.packageName}.playbackfiles", file)
        }
        else -> null
    }
}
