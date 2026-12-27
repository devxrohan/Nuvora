package com.devxrohan.nuvora

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

fun main() {
    val baseline = darkColorScheme(background = Color.Black, surface = Color.Black,
        surfaceContainerLow = Color(0xFF111116), surfaceContainer = Color(0xFF18181F),
        surfaceContainerHigh = Color(0xFF22222E), surfaceContainerHighest = Color(0xFF303038))
    val palettes = NuvoraColorTheme.entries.map { it.colorScheme(baseline) } + baseline +
        baseline.copy(primary = Color(0xFF202020), secondary = Color(0xFF222222),
            tertiary = Color(0xFF212121), secondaryContainer = Color(0xFF22222E),
            outlineVariant = Color(0xFF25252A), onSurfaceVariant = Color(0xFF333333))
    palettes.forEachIndexed { index, original ->
        val corrected = original.withVisibleControls()
        val backgrounds = listOf(corrected.background, corrected.surface, corrected.surfaceContainerLow,
            corrected.surfaceContainer, corrected.surfaceContainerHigh, corrected.surfaceContainerHighest)
        backgrounds.forEach { background ->
            listOf(corrected.primary, corrected.secondary, corrected.tertiary,
                corrected.outline, corrected.outlineVariant, corrected.secondaryContainer).forEach {
                check(controlContrast(it, background) >= 2.999f) { "Control contrast failed: palette $index" }
            }
            listOf(corrected.onSurface, corrected.onSurfaceVariant).forEach {
                check(controlContrast(it, background) >= 4.499f) { "Text contrast failed: palette $index" }
            }
        }
        listOf(corrected.onPrimary to corrected.primary, corrected.onSecondary to corrected.secondary,
            corrected.onTertiary to corrected.tertiary, corrected.onSecondaryContainer to corrected.secondaryContainer).forEach {
            check(controlContrast(it.first, it.second) >= 4.499f)
        }
        check(corrected.background == original.background && corrected.surface == original.surface)
    }
    println("PASS: all 7 themes, baseline and low-contrast dynamic colors retain visible controls and readable text")
}
