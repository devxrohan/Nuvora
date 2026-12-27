package com.devxrohan.nuvora

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun ExpandableSettingsDescription(text: String, enabled: Boolean = true) {
    var expanded by remember(text) { mutableStateOf(false) }
    Text(text,
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(160))
            .tvFocusHighlight(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Button) { expanded = !expanded },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis)
}
