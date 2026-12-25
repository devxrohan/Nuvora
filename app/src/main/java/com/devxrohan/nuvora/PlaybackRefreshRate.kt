package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlaybackRefreshRate(enabled: Boolean, rate: Float) {
    val view = LocalView.current
    val window = view.context.findActivity()?.window ?: return
    DisposableEffect(window, enabled, rate) {
        val original = window.attributes.preferredDisplayModeId
        val display = view.display
        if (enabled && rate > 0 && display != null) {
            val current = display.mode
            val match = display.supportedModes.asSequence()
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .filter {
                    val multiple = (it.refreshRate / rate).roundToInt().coerceAtLeast(1)
                    abs(it.refreshRate - multiple * rate) < 0.15f
                }
                .minByOrNull { abs(it.refreshRate - current.refreshRate) }
            if (match != null && match.modeId != current.modeId) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = match.modeId }
            }
        }
        onDispose {
            if (window.attributes.preferredDisplayModeId != original) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = original }
            }
        }
    }
}
