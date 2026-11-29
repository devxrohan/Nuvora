package com.devxrohan.nuvora

import androidx.compose.ui.graphics.Color

internal object PlayerDebugFlags {
    private val colors = BuildConfig.DEBUG && BuildConfig.PLAYER_DEBUG_COLORS
    val screenBackdrop = if (colors) Color(0xFFFF00FF) else Color.Black
    val rendererBackdrop = if (colors) Color(0xFF00FF00) else Color.Black
    val vlcOptions = if (BuildConfig.DEBUG && BuildConfig.VLC_VERBOSE) listOf("--verbose=2") else emptyList()
    val liveDelayMs = if (BuildConfig.DEBUG) configuredLiveDelay(BuildConfig.PLAYER_LIVE_DELAY_MS) else LIVE_DELAY_MS
}

internal fun configuredLiveDelay(value: Long): Long = value.takeIf { it in 1L..120_000L } ?: LIVE_DELAY_MS
