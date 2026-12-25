package com.devxrohan.nuvora

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun AppSidebar(destinations: List<Destination>, selected: Destination, railFocus: FocusRequester, floating: Boolean, enterContent: () -> Boolean, open: (Destination) -> Unit) {
    if (destinations.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val active = if (selected in destinations) selected else destinations.first()
    val railWidth = televisionBrowseMetrics().railWidth

    val background = if (floating) Modifier else Modifier.background(Color(0xFF171717))
    Box(Modifier.width(railWidth).fillMaxHeight().then(background)) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth()
                .then(if (floating) Modifier.padding(horizontal = 5.dp).background(Color(0xDD1C1C1C), RoundedCornerShape(24.dp)) else Modifier)
                .padding(horizontal = if (floating) 2.dp else 7.dp, vertical = 10.dp)
                .verticalScroll(rememberScrollState()).selectableGroup().focusRestorer().focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            destinations.forEach { destination ->
                val current = destination == active
                val color = if (current) colors.onSurface else colors.onSurfaceVariant
                val initial = if (current) Modifier.focusRequester(railFocus) else Modifier
                Box(
                    initial.size(46.dp).clip(shape)
                        .onPreviewKeyEvent { event ->
                            event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight && enterContent()
                        }
                        .tvFocusHighlight(shape, horizontalInset = if (floating) 5.dp else 0.dp,
                            verticalInset = if (floating) 5.dp else 0.dp)
                        .then(
                            if (floating) Modifier.selectable(
                                selected = current,
                                interactionSource = null,
                                indication = null,
                                role = Role.Tab,
                            ) { open(destination) }
                            else Modifier.selectable(selected = current, role = Role.Tab) { open(destination) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (current) Box(Modifier.size(if (floating) 36.dp else 46.dp)
                        .background(colors.surfaceContainerHighest, shape))
                    DestinationIcon(destination, description = appStringResource(destination.label), tint = color)
                }
            }
        }
    }

    LaunchedEffect(Unit) { withFrameNanos { }; railFocus.requestFocus() }
}
