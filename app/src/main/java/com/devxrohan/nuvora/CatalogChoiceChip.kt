package com.devxrohan.nuvora

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.tvFocusHighlight(verticalInset = 4.dp),
        enabled = enabled,
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (filled) colors.primary else colors.surfaceContainer,
            contentColor = if (filled) colors.onPrimary else colors.onSurface,
        ),
        border = BorderStroke(1.dp, if (filled) colors.primary else colors.outlineVariant),
    ) { content() }
}
