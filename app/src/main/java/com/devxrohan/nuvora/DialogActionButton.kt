package com.devxrohan.nuvora

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Button
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DialogActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val remote = usesTelevisionLayout()
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = modifier.widthIn(max = 224.dp).heightIn(min = 46.dp, max = 62.dp).then(if (remote) Modifier.onFocusChanged { focused = it.isFocused } else Modifier),
        elevation = null,
        border = if (remote && focused) BorderStroke(2.dp, colors.onSurface) else null,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(
            containerColor = colors.onSurface.copy(alpha = .12f),
            contentColor = colors.onSurface,
            disabledContainerColor = colors.onSurface.copy(alpha = .05f),
        ),
        contentPadding = contentPadding,
        content = content,
    )
}
