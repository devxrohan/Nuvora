package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaybackStartupProgress(label: String, modifier: Modifier = Modifier, overVideo: Boolean = false) {
    Surface(
        modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (overVideo) Color(0xE6181818) else Color.Transparent,
        contentColor = if (overVideo) Color.White else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppLoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
