package com.devxrohan.nuvora

import com.lingjhf.vlc_player.NativePlaybackState
import kotlinx.coroutines.flow.first
import kotlin.math.abs

private const val SEEK_IGNORED_AFTER_MOVES = 12
private val liveSeekStates = setOf("opening", "playing", "buffering", "paused")

/** Wait for playback to move or stop. Track and buffering updates alone do not reject a seek. */
internal suspend fun awaitLiveSeek(
    player: AdaptivePlaybackEngine,
    originMs: Long,
    targetMs: Long,
): NativePlaybackState {
    var lastPositionMs = originMs
    var moves = 0
    var echoed = false
    var echoPassed = false
    return player.state.first { snapshot ->
        if (snapshot.state !in liveSeekStates) return@first true
        val position = snapshot.position
        if (position == 0L && targetMs > 3000) return@first false
        if (position == targetMs && !echoPassed && abs(targetMs - originMs) > 3000) {
            echoed = true
            lastPositionMs = position
            return@first false
        }
        if (echoed && position != targetMs) echoPassed = true
        if (liveSeekLanded(position, originMs, targetMs)) return@first true
        if (position != lastPositionMs) {
            lastPositionMs = position
            moves++
        }
        moves >= SEEK_IGNORED_AFTER_MOVES
    }
}

internal fun liveSeekLanded(positionMs: Long, originMs: Long, targetMs: Long): Boolean {
    if (positionMs == 0L && targetMs > 3000) return false
    val asked = targetMs - originMs
    if (asked == 0L) return abs(positionMs - targetMs) <= 750
    val shortBy = minOf(abs(asked) / 2, 3000)
    return if (asked < 0) positionMs <= targetMs + shortBy
    else positionMs >= targetMs - shortBy
}

internal fun NativePlaybackState.canContinueLiveSeek(): Boolean =
    state == "playing" || state == "buffering" || state == "paused"
