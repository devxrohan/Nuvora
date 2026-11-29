package com.devxrohan.nuvora

import android.os.SystemClock
import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class PlaybackDiagnostics(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val write: (String) -> Unit = { Log.d("NuvoraPlayback", it) },
) {
    private val start = clock()

    fun opened(index: Int, stream: StreamResult, position: Long, keptPicture: Boolean) {
        val host = stream.url.toHttpUrlOrNull()?.host.orEmpty()
        event("open", "index=$index host=$host positionMs=$position keptPicture=$keptPicture")
    }

    fun checked(result: PlaybackSourceCheck?) {
        if (result != null) event("check", "kind=${result.kind} status=${result.status} reachability=${result.reachability}")
    }

    fun firstPicture(index: Int) = event("firstPicture", "index=$index")
    fun engine(media3: Boolean) = event("engine", if (media3) "media3" else "vlc decoder=unverified")
    fun decoder(name: String, hardware: Boolean?) = event("decoder", "name=$name hardware=${hardware ?: "unknown"}")
    fun format(width: Int, height: Int, frameRate: Float, bitrate: Int) =
        event("format", "width=$width height=$height fps=$frameRate bitrate=$bitrate")
    fun media3Summary(bytes: Long, rendered: Int, dropped: Int, stalls: Int, stallMs: Long) =
        event("media3Summary", "httpBytes=$bytes rendered=$rendered dropped=$dropped stalls=$stalls stallMs=$stallMs")
    fun recovery(index: Int, retry: Int) = event("recovery", "index=$index retry=$retry")
    fun failover(index: Int) = event("failover", "index=$index")
    fun seek(position: Long) = event("seek", "positionMs=$position")
    fun health(value: PlaybackSmoothness) = event("health", "verdict=$value")
    fun ended() = event("end", "")

    private fun event(name: String, details: String) = write("QoE $name atMs=${(clock() - start).coerceAtLeast(0)} $details".trimEnd())
}
