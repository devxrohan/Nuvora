package com.devxrohan.nuvora

import com.lingjhf.vlc_player.NativePlaybackState
import kotlin.math.abs
import kotlin.math.roundToLong

internal const val LIVE_DELAY_MS = 8_000L
private const val ASSUMED_SEGMENT_MS = 10_000L

internal class LiveWindow private constructor(
    private val lengthMs: Long,
    val segmentMs: Long,
    val fraction: Float,
) {
    val startFraction = (2.0 * segmentMs / lengthMs).toFloat()
    val endFraction = (1.0 - segmentMs.toDouble() / lengthMs).toFloat()
    val atLive = behind(fraction) <= PlayerDebugFlags.liveDelayMs + segmentMs * 3

    fun behind(fraction: Float): Long = (lengthMs * (1.0 - fraction.coerceIn(0f, 1f))).roundToLong()

    fun clamp(fraction: Float): Float = fraction.coerceIn(startFraction, endFraction)

    fun positionAt(positionMs: Long, fraction: Float): Long =
        (positionMs + lengthMs * (fraction - this.fraction).toDouble()).roundToLong().coerceAtLeast(0)

    fun fractionAt(targetMs: Long, positionMs: Long): Float =
        clamp((fraction + (targetMs - positionMs).toDouble() / lengthMs).toFloat())

    fun step(deltaMs: Long): Float? {
        val target = clamp((fraction + deltaMs.toDouble() / lengthMs).toFloat())
        return target.takeIf { abs(it - fraction) * lengthMs >= 500 }
    }

    companion object {
        fun from(snapshot: NativePlaybackState, segmentMs: Long?): LiveWindow? {
            val segment = segmentMs ?: ASSUMED_SEGMENT_MS
            val fraction = snapshot.positionFraction?.takeIf { it.isFinite() && it in 0f..1f } ?: return null
            if (snapshot.duration <= 0 || snapshot.duration <= segment * 3) return null
            return LiveWindow(snapshot.duration, segment, fraction)
                .takeIf { it.startFraction < it.endFraction }
        }
    }
}

internal fun hlsTargetDurationMs(playlist: String): Long? = playlist.lineSequence()
    .map(String::trim)
    .firstNotNullOfOrNull { line ->
        line.takeIf { it.startsWith("#EXT-X-TARGETDURATION:") }
            ?.substringAfter(':')?.trim()?.toLongOrNull()?.takeIf { it in 1..(Long.MAX_VALUE / 4_000) }
            ?.times(1000)
    }
