package com.devxrohan.nuvora

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

internal enum class PlayerRailKind(val label: String) { Volume("Volume"), Brightness("Brightness") }

internal data class PlayerRailLevel(val normal: Float, val boost: Float)

internal fun playerRailLevel(value: Int, maximum: Int): PlayerRailLevel {
    val cap = maximum.coerceAtLeast(1)
    val clamped = value.coerceIn(0, cap)
    return PlayerRailLevel(minOf(clamped, 100).toFloat() / cap, (clamped - 100).coerceAtLeast(0).toFloat() / cap)
}

@Composable
internal fun PlayerVolumeRail(kind: PlayerRailKind, value: Int, maximum: Int, modifier: Modifier = Modifier) {
    val fill = playerRailLevel(value, maximum)
    Column(modifier.padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(kind.label, style = MaterialTheme.typography.labelSmall, color = PlayerChromeStyle.Foreground)
        Text("${value.coerceIn(0, maximum.coerceAtLeast(1))}%", style = MaterialTheme.typography.labelLarge,
            color = PlayerChromeStyle.Foreground)
        Box(Modifier.width(6.dp).height(112.dp).clip(RoundedCornerShape(3.dp)).background(PlayerChromeStyle.Track)) {
            if (fill.boost > 0f) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .fillMaxHeight(fill.normal + fill.boost).background(PlayerChromeStyle.Boost))
            if (fill.normal > 0f) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .fillMaxHeight(fill.normal).background(PlayerChromeStyle.Foreground))
        }
    }
}
