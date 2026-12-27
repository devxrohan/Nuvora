package com.devxrohan.nuvora

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

internal fun controlContrast(first: Color, second: Color): Float =
    (max(first.luminance(), second.luminance()) + .05f) /
        (min(first.luminance(), second.luminance()) + .05f)

internal fun visibleControlColor(color: Color, background: Color, minimum: Float): Color {
    if (controlContrast(color, background) >= minimum) return color
    val target = if (controlContrast(Color.White, background) >= controlContrast(Color.Black, background))
        Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(12) {
        val amount = (low + high) / 2f
        if (controlContrast(lerp(color, target, amount), background) >= minimum) high = amount
        else low = amount
    }
    return lerp(color, target, high)
}

internal fun ColorScheme.withVisibleControls(): ColorScheme {
    val controlBackground = listOf(background, surface, surfaceContainerLow, surfaceContainer,
        surfaceContainerHigh, surfaceContainerHighest).maxBy { it.luminance() }
    val active = visibleControlColor(primary, controlBackground, 3f)
    val secondaryActive = visibleControlColor(secondary, controlBackground, 3f)
    val tertiaryActive = visibleControlColor(tertiary, controlBackground, 3f)
    val secondaryTrack = visibleControlColor(secondaryContainer, controlBackground, 3f)
    return copy(
        primary = active,
        onPrimary = visibleControlColor(onPrimary, active, 4.5f),
        secondary = secondaryActive,
        onSecondary = visibleControlColor(onSecondary, secondaryActive, 4.5f),
        tertiary = tertiaryActive,
        onTertiary = visibleControlColor(onTertiary, tertiaryActive, 4.5f),
        onSurface = visibleControlColor(onSurface, controlBackground, 4.5f),
        onSurfaceVariant = visibleControlColor(onSurfaceVariant, controlBackground, 4.5f),
        outline = visibleControlColor(outline, controlBackground, 3f),
        outlineVariant = visibleControlColor(outlineVariant, controlBackground, 3f),
        secondaryContainer = secondaryTrack,
        onSecondaryContainer = visibleControlColor(onSecondaryContainer, secondaryTrack, 4.5f),
    )
}
