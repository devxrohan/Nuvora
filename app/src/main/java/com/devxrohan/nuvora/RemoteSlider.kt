package com.devxrohan.nuvora

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*

internal fun steppedSliderValue(value: Float, minimum: Float, maximum: Float, step: Float, direction: Int): Float =
    (value + step * direction).coerceIn(minimum, maximum)

internal fun Modifier.remoteSliderKeys(
    enabled: Boolean, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, commit: (Float) -> Unit,
): Modifier {
    if (!enabled) return this
    return onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionLeft -> -1
            Key.DirectionRight -> 1
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) {
            val next = steppedSliderValue(value, range.start, range.endInclusive, step, direction)
            if (next != value) commit(next)
        }
        true
    }
}
