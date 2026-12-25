package com.devxrohan.nuvora

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun ExpandableText(text: String, modifier: Modifier = Modifier, collapsedLines: Int = 3) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var truncated by remember(text, collapsedLines) { mutableStateOf(false) }
    Column(modifier.animateContentSize()) {
        Text(text, maxLines = if (expanded) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow })
        if (truncated || expanded) TextButton(onClick = { expanded = !expanded }) {
            ActionLabel(if (expanded) appTranslatedText("Show less") else appTranslatedText("Show more"))
        }
    }
}
