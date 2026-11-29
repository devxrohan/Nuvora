package com.devxrohan.nuvora

import kotlin.math.roundToInt

internal enum class SubtitleFont(val label: String, val vlcFamily: String?) {
    Standard("Default", null),
    Serif("Serif", "serif"),
    Monospace("Monospace", "monospace"),
}

internal val subtitleTextColors = linkedMapOf(
    0xFFFFFFFF.toInt() to "White", 0xFFFFEB3B.toInt() to "Yellow", 0xFF4DD0E1.toInt() to "Cyan",
    0xFF81C784.toInt() to "Green", 0xFFE040FB.toInt() to "Magenta", 0xFFEF5350.toInt() to "Red",
    0xFF000000.toInt() to "Black",
)
internal val subtitleEncodings = linkedMapOf(
    "" to "Auto", "Windows-1250" to "Central European", "Windows-1251" to "Cyrillic",
    "Windows-1252" to "Western", "Windows-1253" to "Greek", "Windows-1254" to "Turkish",
    "Windows-1255" to "Hebrew", "Windows-1256" to "Arabic", "Windows-1257" to "Baltic",
    "Windows-1258" to "Vietnamese",
)
internal val subtitleOutlines = linkedMapOf(0 to "None", 2 to "Thin", 4 to "Normal", 6 to "Thick")

internal fun relativeSubtitleSize(size: Int): Int = if (size <= 0) 24 else (528.0 / size).roundToInt().coerceIn(8, 60)

internal fun subtitleRelativeScale(size: Int): Double = if (size <= 0) 24.0 else (528.0 / size).coerceIn(6.6, 60.0)

private fun alphaByte(opacity: Float): Int = (opacity.coerceIn(0f, 1f) * 255).roundToInt()

internal fun SettingsState.subtitleVlcOptions(): List<String> = buildList {
    add("--freetype-rel-fontsize=${relativeSubtitleSize(subtitleSize)}")
    add("--freetype-color=${subtitleColor and 0xFFFFFF}")
    add("--freetype-opacity=${alphaByte(subtitleTextOpacity)}")
    add("--freetype-background-opacity=0")
    add("--freetype-outline-color=0")
    add("--freetype-outline-opacity=255")
    add("--freetype-outline-thickness=$subtitleOutline")
    subtitleFont.vlcFamily?.let { add("--freetype-font=$it") }
    if (subtitleBold) add("--freetype-bold")
    if (subtitleEncoding.isNotEmpty() && subtitleEncoding in subtitleEncodings) add("--subsdec-encoding=$subtitleEncoding")
}

internal data class SubtitleLiveLook(
    val textScale: Int, val color: Int, val boxColor: Int, val boxOpacity: Int,
    val outline: Int, val raise: Double,
)

internal fun SettingsState.subtitleLiveLook(createdRelativeSize: Int) = SubtitleLiveLook(
    textScale = (100.0 * createdRelativeSize / subtitleRelativeScale(subtitleSize)).roundToInt().coerceIn(10, 500),
    color = subtitleColor or 0xFF000000.toInt(),
    boxColor = 0,
    boxOpacity = 0,
    outline = subtitleOutline,
    raise = subtitleRaise.toDouble(),
)
