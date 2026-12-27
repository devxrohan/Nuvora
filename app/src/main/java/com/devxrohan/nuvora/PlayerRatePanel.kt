package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerRatePanel(selected: Float, close: () -> Unit, pick: (Float) -> Unit) {
    val remote = usesTelevisionLayout()
    val rates = remember { listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f) }
    val initial = remember { rates.indexOf(selected).coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = if (remote) initial else 0)
    val focus = remember { FocusRequester() }
    val title = appStringResource(R.string.player_playback_speed)
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; entered = true }
    val scrimAlpha by animateFloatAsState(if (entered) .32f else 0f, tween(170), label = "Play rate scrim")
    BackHandler(onBack = close)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = scrimAlpha))
            .focusProperties { canFocus = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close))
        val listHeight = (maxHeight - 112.dp).coerceIn(48.dp, if (remote) 220.dp else 180.dp)
        Surface(Modifier.widthIn(max = if (remote) 360.dp else 300.dp).fillMaxWidth(.88f)
            .graphicsLayer { alpha = (scrimAlpha / .32f).coerceIn(0f, 1f) }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
            .semantics { paneTitle = title }, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.fillMaxWidth().heightIn(min = 48.dp, max = listHeight), state = list) {
                    itemsIndexed(rates, key = { _, rate -> rate }) { index, rate ->
                        val initialFocus = if (remote && index == initial) Modifier.focusRequester(focus) else Modifier
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).then(initialFocus)
                            .tvFocusHighlight(MaterialTheme.shapes.small)
                            .selectable(rate == selected, role = Role.RadioButton, onClick = { pick(rate); close() }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(rate == selected, onClick = null, modifier = Modifier.padding(end = 8.dp))
                            Text(rate.toString().removeSuffix(".0") + "\u00d7", Modifier.weight(1f).padding(vertical = 6.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) }
                }
            }
        }
        LaunchedEffect(remote) {
            if (remote) { withFrameNanos { }; focus.requestFocus() }
        }
    }
}
