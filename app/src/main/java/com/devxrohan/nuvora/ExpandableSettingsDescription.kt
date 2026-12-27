package com.devxrohan.nuvora

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ExpandableSettingsDescription(text: String, enabled: Boolean = true) {
    var expanded by remember(text) { mutableStateOf(false) }
    var truncated by remember(text) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize(tween(160))) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout -> if (!expanded) truncated = layout.hasVisualOverflow })
        if (truncated || expanded) TextButton(
            onClick = { expanded = !expanded }, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            modifier = Modifier.tvFocusHighlight(MaterialTheme.shapes.small),
        ) {
            Text(appStringResource(if (expanded) R.string.settings_see_less else R.string.settings_see_more))
        }
    }
}
