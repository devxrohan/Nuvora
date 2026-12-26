package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class PlayerTransientMessage {
    // Each show replaces the event so a repeated key press also restarts the timer.
    private class Event(val text: String?, val rail: PlayerRailKind? = null, val level: Int = 0, val maximum: Int = 100, val seekOnLeft: Boolean? = null)
    private data class SwipeSeek(val deltaSeconds: Long, val targetSeconds: Long, val active: Boolean)
    private val current = mutableStateOf<Event?>(null)
    private val swipeSeek = mutableStateOf<SwipeSeek?>(null)

    fun previewSwipeSeek(fromMs: Long, targetMs: Long) {
        swipeSeek.value = SwipeSeek((targetMs - fromMs) / 1000L, targetMs / 1000L, active = true)
    }

    fun finishSwipeSeek(commit: Boolean) {
        swipeSeek.value = if (commit) swipeSeek.value?.copy(active = false) else null
    }

    fun show(text: String?) {
        current.value = text?.let { Event(it) }
    }

    fun showSeek(seconds: Long, left: Boolean) {
        current.value = Event(if (seconds >= 0) "+${seconds}s" else "${seconds}s", seekOnLeft = left)
    }

    fun showLevel(kind: PlayerRailKind, level: Int, maximum: Int = 100, hint: String? = null) {
        current.value = Event(hint, kind, level, maximum)
    }

    @Composable
    fun Overlay(fallback: String?, modifier: Modifier = Modifier) {
        val event = current.value
        LaunchedEffect(event) {
            if (event != null) {
                delay(1150)
                if (current.value === event) show(null)
            }
        }
        val swipe = swipeSeek.value
        LaunchedEffect(swipe?.active) {
            if (swipe?.active == false) {
                delay(850)
                swipeSeek.value = null
            }
        }
        Box(modifier) {
            if (swipe != null) {
                val seconds = swipe.deltaSeconds
                val delta = if (seconds == 0L) "0s" else {
                    val sign = if (seconds > 0L) "+" else "−"
                    val magnitude = kotlin.math.abs(seconds)
                    sign + if (magnitude < 60L) "$magnitude s" else formatClock(magnitude * 1000L)
                }
                Surface(Modifier.align(Alignment.Center).offset(y = (-72).dp),
                    shape = RoundedCornerShape(14.dp), color = Color.Black.copy(alpha = .8f),
                    contentColor = Color.White) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(formatClock(swipe.targetSeconds * 1000L))
                        Text(delta, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                    }
                }
                return@Box
            }
            val rail = event?.rail
            if (rail != null) {
                PlayerVolumeRail(rail, event.level, event.maximum,
                    Modifier.align(if (rail == PlayerRailKind.Volume) Alignment.CenterStart else Alignment.CenterEnd)
                        .displayCutoutPadding().padding(horizontal = 12.dp))
            }
            val seekSide = event?.seekOnLeft
            if (seekSide != null) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(.5f).align(if (seekSide) Alignment.CenterStart else Alignment.CenterEnd),
                    contentAlignment = Alignment.Center) {
                    val opacity = androidx.compose.runtime.remember(event) { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(event) {
                        opacity.animateTo(1f, androidx.compose.animation.core.tween(130))
                        delay(620)
                        opacity.animateTo(0f, androidx.compose.animation.core.tween(240))
                    }
                    Text(event?.text.orEmpty(), modifier = Modifier.graphicsLayer { alpha = opacity.value },
                        color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
                }
                return@Box
            }
            val text = event?.text ?: fallback
            if (text != null) Surface(
                Modifier.align(Alignment.Center).offset(y = (-72).dp),
                shape = RoundedCornerShape(14.dp), color = Color.Black.copy(alpha = 0.78f),
                contentColor = Color.White,
            ) {
                Text(text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}
