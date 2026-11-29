package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class TvBrowseMetrics(val railWidth: Dp, val posterWidth: Dp, val heroHeight: Dp)

internal fun televisionBrowseScale(widthDp: Int): Float =
    if (widthDp <= 0) 1f else (widthDp / 1280f).coerceIn(.78f, 1f)

@Composable
internal fun televisionBrowseMetrics(): TvBrowseMetrics {
    val scale = televisionBrowseScale(LocalConfiguration.current.screenWidthDp)
    return TvBrowseMetrics(62.dp, (176f * scale).dp, (430f * scale).dp)
}
