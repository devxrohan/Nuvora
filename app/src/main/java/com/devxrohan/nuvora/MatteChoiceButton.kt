package com.devxrohan.nuvora

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun MatteChoiceButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val remote = usesTelevisionLayout()
    val emphasis by animateFloatAsState(if (hovered || remote && focused) 1f else 0f, label = "Choice outline")
    val palette = MaterialTheme.colorScheme
    val edge = Brush.linearGradient(listOf(
        palette.onSurface.copy(alpha = .16f + emphasis * .40f),
        palette.primary.copy(alpha = .10f + emphasis * .80f),
        palette.onSurface.copy(alpha = .16f + emphasis * .32f),
    ))
    Row(modifier.background(palette.surfaceContainerHigh.copy(alpha = .68f), CircleShape)
        .border(1.dp, edge, CircleShape).padding(2.dp).focusGroup()) {
        TextButton(onClick = onClick,
            modifier = Modifier.onFocusChanged { focused = it.isFocused }.hoverable(interaction),
            shape = CircleShape,
            colors = ButtonDefaults.textButtonColors(containerColor = Color.Transparent, contentColor = palette.onSurface),
            contentPadding = PaddingValues(horizontal = 15.dp, vertical = 5.dp),
        ) { content() }
    }
}
