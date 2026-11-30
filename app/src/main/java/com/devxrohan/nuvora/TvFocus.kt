package com.devxrohan.nuvora

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val TvLightControlFocus = Color(0xFFE3273B)

@Composable
internal fun Modifier.tvFocusHighlight(
    shape: Shape = CircleShape,
    verticalInset: Dp = 0.dp,
    horizontalInset: Dp = 0.dp,
): Modifier {
    if (!usesTelevisionLayout()) return this
    var focused by remember { mutableStateOf(false) }
    val outline = MaterialTheme.colorScheme.onSurface
    return onFocusChanged { focused = it.isFocused }.drawWithContent {
        if (!focused) {
            drawContent()
        } else {
            val stroke = 2.dp.toPx()
            val x = horizontalInset.toPx() + stroke / 2
            val y = verticalInset.toPx() + stroke / 2
            val frame = shape.createOutline(Size((size.width - 2 * x).coerceAtLeast(0f),
                (size.height - 2 * y).coerceAtLeast(0f)), layoutDirection, this)
            drawContent()
            translate(x, y) {
                drawOutline(frame, outline.copy(alpha = .08f))
                drawOutline(frame, outline, style = Stroke(stroke))
            }
        }
    }
}

@Composable
internal fun Modifier.tvIconFocus(): Modifier = tvFocusHighlight(verticalInset = 4.dp, horizontalInset = 4.dp)

@Composable
internal fun LightPlaybackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val television = usesTelevisionLayout()
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = if (television) modifier.onFocusChanged { focused = it.isFocused } else modifier,
        shape = shape,
        enabled = enabled,
        border = if (television && focused) BorderStroke(2.dp, TvLightControlFocus) else null,
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        content = content,
    )
}
