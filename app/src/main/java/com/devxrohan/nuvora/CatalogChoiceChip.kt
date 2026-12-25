package com.devxrohan.nuvora

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun CatalogChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = CatalogChoiceButton(onClick, modifier.semantics { this.selected = selected }, selected = selected, content = label)

@Composable
internal fun CatalogChoiceButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    val filled = selected || pressed
    val remote = usesTelevisionLayout()
    var focused by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.widthIn(max = 208.dp).heightIn(min = 44.dp, max = 58.dp).then(if (remote) Modifier.onFocusChanged { focused = it.isFocused } else Modifier),
        enabled = enabled,
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (filled) colors.primary else colors.surfaceContainer,
            contentColor = if (filled) colors.onPrimary else colors.onSurface,
        ),
        border = if (remote && focused) BorderStroke(2.dp, if (filled) colors.onPrimary else colors.onSurface)
            else BorderStroke(1.dp, if (filled) colors.primary else colors.outlineVariant),
    ) { content() }
}
