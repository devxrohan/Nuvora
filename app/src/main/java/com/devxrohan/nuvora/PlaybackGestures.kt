package com.devxrohan.nuvora

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.lingjhf.vlc_player.NativePlaybackState
import com.lingjhf.vlc_player.NativePlayerDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

@Composable
internal fun PlaybackGestures(
    settings: SettingsState,
    snapshot: () -> NativePlaybackState,
    device: NativePlayerDevice,
    volume: PlaybackVolume,
    showControls: () -> Unit,
    toggleControls: () -> Unit,
    message: PlayerTransientMessage,
    seek: (Long) -> Unit,
    previewSeek: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val readSnapshot by rememberUpdatedState(snapshot)
    val reveal by rememberUpdatedState(showControls)
    val toggle by rememberUpdatedState(toggleControls)
    val seekTo by rememberUpdatedState(seek)
    val preview by rememberUpdatedState(previewSeek)
    fun clamp(target: Long): Long {
        val duration = readSnapshot().duration
        return if (duration > 0) target.coerceIn(0, duration) else target.coerceAtLeast(0)
    }

    Box(modifier.fillMaxSize()
        .pointerInput(settings.doubleTap, settings.seekSeconds) {
            detectTapGestures(onTap = { toggle() }, onDoubleTap = if (!settings.doubleTap) null else ({ point ->
                val state = readSnapshot()
                if (state.isSeekable) {
                    val step = if (point.x < size.width / 2) -settings.seekSeconds else settings.seekSeconds
                    seekTo(clamp(state.position + step * 1000L))
                    message.showSeek(step.toLong(), point.x < size.width / 2)
                }
            }))
        }
        .pointerInput(settings.swipeSeek) {
            if (!settings.swipeSeek) return@pointerInput
            var target: Long? = null
            var distance = 0f
            var relativeSeek = 0L
            var duration = 0L
            detectHorizontalDragGestures(
                onDragStart = {
                    val state = readSnapshot()
                    duration = state.duration
                    target = state.position.takeIf { state.isSeekable && duration > 0L }
                    if (target != null) {
                        reveal()
                        message.previewSwipeSeek(state.position, state.position)
                    }
                    distance = 0f
                    relativeSeek = 0L
                },
                onDragEnd = {
                    if (target != null) {
                        if (kotlin.math.abs(relativeSeek) >= 1000L) seekTo(clamp(readSnapshot().position + relativeSeek))
                        reveal()
                    }
                    message.finishSwipeSeek(commit = target != null)
                    target = null
                    preview(null)
                },
                onDragCancel = {
                    target = null
                    preview(null)
                    message.finishSwipeSeek(commit = false)
                },
            ) { change, delta ->
                if (target != null && size.width > 0) {
                    change.consume()
                    distance += delta
                    val fraction = 2.0 * distance / size.width
                    val offset = duration * fraction * kotlin.math.abs(fraction)
                    val current = readSnapshot().position
                    val position = (current + offset.roundToLong()).coerceIn(0L, duration)
                    relativeSeek = position - current
                    target = position
                    preview(position.toFloat() / duration)
                    message.previewSwipeSeek(current, position)
                }
            }
        }
        .pointerInput(settings.leftGesture, settings.rightGesture, settings.maxVolumePercent, device, volume) {
            coroutineScope {
                var pending: Channel<Double>? = null
                var writer: Job? = null
                var travel = 0.0
                var gesture = PlayerGesture.none
                detectVerticalDragGestures(
                    onDragStart = { point ->
                        pending?.close()
                        writer?.cancel()
                        travel = 0.0
                        gesture = if (point.x < size.width / 2) settings.leftGesture else settings.rightGesture
                        val mode = gesture
                        if (mode != PlayerGesture.none) {
                            val changes = Channel<Double>(Channel.CONFLATED)
                            pending = changes
                            writer = launch {
                                if (mode == PlayerGesture.volume) {
                                    try {
                                        val maximum = settings.maxVolumePercent
                                        val drag = VolumeDrag(volume.read().coerceAtMost(maximum))
                                        for (offset in changes) {
                                            val actual = volume.set(drag.level(offset, maximum), maximum)
                                            message.showLevel(PlayerRailKind.Volume, actual, maximum,
                                                hint = "Swipe again to boost".takeIf { drag.showBoostHint(offset, maximum) })
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: IllegalStateException) {
                                        message.show("Volume is unavailable")
                                    }
                                } else {
                                    val start = device.brightness() ?: .5
                                    for (offset in changes) {
                                        val level = (start + offset).coerceIn(0.0, 1.0)
                                        device.setBrightness(level)
                                        message.showLevel(PlayerRailKind.Brightness, (level * 100).toInt())
                                    }
                                }
                            }
                        }
                    },
                    onDragEnd = { pending?.close(); pending = null },
                    onDragCancel = { pending?.close(); pending = null },
                ) { change, delta ->
                    if (gesture != PlayerGesture.none && size.height > 0) {
                        change.consume()
                        travel -= delta.toDouble() / size.height
                        pending?.trySend(travel)
                    }
                }
            }
        })
}
