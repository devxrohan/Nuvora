package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ActionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = 2,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign = TextAlign.Unspecified,
    maxWidth: Dp = Dp.Unspecified,
) {
    val maximum = style.fontSize.value.takeIf { it.isFinite() && it > 0f } ?: 14f
    val minimum = minOf(12f, maximum)
    val foreground = when {
        color != Color.Unspecified -> color
        style.color != Color.Unspecified -> style.color
        else -> LocalContentColor.current
    }
    BasicText(
        text = text,
        modifier = modifier.then(if (maxWidth == Dp.Unspecified) Modifier else Modifier.widthIn(max = maxWidth)),
        style = style.copy(color = foreground,
            textAlign = if (textAlign == TextAlign.Unspecified) style.textAlign else textAlign),
        maxLines = maxLines.coerceIn(1, 2),
        overflow = overflow,
        autoSize = if (maximum > minimum) TextAutoSize.StepBased(minimum.sp, maximum.sp) else null,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionFlow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(modifier = modifier, horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}
