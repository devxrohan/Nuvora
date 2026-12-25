package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerPanelPage(title: String, divider: Color, back: () -> Unit, close: () -> Unit, content: @Composable () -> Unit) {
    val focus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) false
        else { back(); true }
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back, modifier = Modifier.focusRequester(focus).tvFocusHighlight(verticalInset = 4.dp)) {
                ActionLabel(appStringResource(R.string.setup_previous), color = Color.White)
            }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Color.White)
            TextButton(onClick = close, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.nuvora_close), color = Color.White) }
        }
        HorizontalDivider(color = divider)
        Spacer(Modifier.height(8.dp))
        content()
    }
    LaunchedEffect(remote) { if (remote) focus.requestFocus() }
}
