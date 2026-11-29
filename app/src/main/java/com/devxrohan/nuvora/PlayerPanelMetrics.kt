package com.devxrohan.nuvora

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
internal data class PlayerPanelMetrics(
    val edge: Dp,
    val verticalInset: Dp,
    val panelPadding: Dp,
    val labelSize: TextUnit,
    val detailSize: TextUnit,
    val tabSize: TextUnit,
    val secondaryText: Color,
    val divider: Color,
) {
    companion object {
        private val touch = PlayerPanelMetrics(0.dp, 0.dp, 14.dp, 14.sp, 12.sp, 13.sp, Color(0xB3FFFFFF), Color(0x24FFFFFF))
        private val television = PlayerPanelMetrics(48.dp, 24.dp, 18.dp, 17.sp, 14.sp, 16.sp, Color(0xD9FFFFFF), Color(0x3DFFFFFF))

        fun forTelevision(remote: Boolean) = if (remote) television else touch
    }
}
