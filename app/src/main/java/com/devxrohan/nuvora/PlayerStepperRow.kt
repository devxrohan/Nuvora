package com.devxrohan.nuvora

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
internal fun PlayerStepperRow(
    title: String,
    value: String,
    decrease: (() -> Unit)?,
    increase: (() -> Unit)?,
    reset: (() -> Unit)?,
    decreaseCoarse: (() -> Unit)? = decrease,
    increaseCoarse: (() -> Unit)? = increase,
) {
    val remote = usesTelevisionLayout()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val input = if (remote) Modifier.tvFocusHighlight(shape).onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { event ->
            val repeated = event.nativeKeyEvent.repeatCount > 0
            when (event.key) {
                Key.DirectionLeft -> if (event.type == KeyEventType.KeyDown) {
                    (if (repeated) decreaseCoarse else decrease)?.invoke()
                }
                Key.DirectionRight -> if (event.type == KeyEventType.KeyDown) {
                    (if (repeated) increaseCoarse else increase)?.invoke()
                }
                else -> {
                    if (!event.key.activatesPlayerControl()) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown && !repeated) reset?.invoke()
                }
            }
            true
        }.focusable() else Modifier
    val resetDescription = appStringResource(R.string.ui_reset_btn) + " · " + title
    Row(
        Modifier.fillMaxWidth().then(input).heightIn(min = 48.dp)
            .background(if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent, shape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        PlayerStepButton("−", "Decrease $title", remote, decrease, decreaseCoarse)
        PlayerStepButton("+", "Increase $title", remote, increase, increaseCoarse)
        if (reset != null) TextButton(
            onClick = reset,
            modifier = Modifier.widthIn(max = 48.dp)
                .focusProperties { canFocus = !remote }
                .semantics { contentDescription = resetDescription },
            contentPadding = PaddingValues(2.dp),
        ) { ActionLabel("↺") }
    }
}

@Composable
private fun PlayerStepButton(
    glyph: String,
    label: String,
    remote: Boolean,
    step: (() -> Unit)?,
    coarseStep: (() -> Unit)?,
) {
    val interactions = remember { MutableInteractionSource() }
    var repeated by remember { mutableStateOf(false) }
    val coarse by rememberUpdatedState(coarseStep)
    LaunchedEffect(interactions) {
        interactions.interactions.collectLatest { event ->
            if (event is PressInteraction.Press) {
                repeated = false
                while (true) {
                    delay(400)
                    val callback = coarse ?: break
                    repeated = true
                    callback()
                }
            }
            if (event is PressInteraction.Cancel) repeated = false
        }
    }
    TextButton(
        onClick = {
            if (!repeated) step?.invoke()
            repeated = false
        },
        enabled = step != null,
        interactionSource = interactions,
        modifier = Modifier.widthIn(max = 48.dp)
            .focusProperties { canFocus = !remote }
            .semantics { contentDescription = label },
        contentPadding = PaddingValues(2.dp),
    ) { ActionLabel(glyph) }
}
