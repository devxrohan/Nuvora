package com.devxrohan.nuvora

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SourceSectionCard(
    title: String,
    badge: String? = null,
    tonal: Boolean = false,
    collapsible: Boolean = false,
    resumeKey: Long? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(title) { mutableStateOf(true) }
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val detailList = LocalDetailListState.current
    var lastReveal by rememberSaveable(title) { mutableStateOf<Long?>(null) }
    LaunchedEffect(resumeKey) {
        if (resumeKey != null && resumeKey != lastReveal) {
            lastReveal = resumeKey
            expanded = true
            withFrameNanos { }
            if (detailList?.isScrollInProgress != true) requester.bringIntoView()
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (tonal) colors.surfaceContainer else colors.surfaceContainerHighest.copy(alpha = .30f),
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = .16f)),
    ) {
        val contentGap = if (tonal) 12.dp else 8.dp
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth().bringIntoViewRequester(requester),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                badge?.let {
                    if (tonal) Surface(shape = MaterialTheme.shapes.small, color = colors.surfaceContainerHighest) {
                        Text(it, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium)
                    } else Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                if (collapsible) {
                    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "Discovery panel arrow")
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(44.dp).tvIconFocus()) {
                        val label = appStringResource(if (expanded) R.string.source_discovery_collapse else R.string.source_discovery_expand)
                        Icon(painterResource(R.drawable.ic_action_chevron), label, Modifier.size(20.dp).rotate(rotation))
                    }
                }
            }
            if (collapsible) AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(expandFrom = Alignment.Top, animationSpec = androidx.compose.animation.core.tween(200)) +
                    fadeIn(androidx.compose.animation.core.tween(150)),
                exit = shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = androidx.compose.animation.core.tween(190)) +
                    fadeOut(androidx.compose.animation.core.tween(145)),
            ) {
                Column(Modifier.padding(top = contentGap),
                    verticalArrangement = Arrangement.spacedBy(contentGap)) { content() }
            } else Column(Modifier.padding(top = contentGap),
                verticalArrangement = Arrangement.spacedBy(contentGap)) { content() }
        }
    }
}

@Composable
internal fun SourceDiscoveryCard(title: String, count: Int, label: String, open: () -> Unit) {
    if (count == 0) return
    SourceSectionCard(title, count.toString()) {
        val width = if (usesTelevisionLayout()) Modifier.widthIn(max = 300.dp) else Modifier
        OutlinedButton(onClick = open, modifier = width.fillMaxWidth().tvFocusHighlight(verticalInset = 4.dp)) {
            ActionLabel(label)
        }
    }
}

@Composable
internal fun DiscoveryActionButton(label: String, refresh: Boolean = false, loading: Boolean = false, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    val colors = MaterialTheme.colorScheme
    val remote = usesTelevisionLayout()
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Button(
            onClick = { if (!loading) onClick() },
            enabled = remote || !loading,
            modifier = Modifier.widthIn(max = 288.dp).fillMaxWidth().heightIn(min = 48.dp)
                .then(if (remote) Modifier.onFocusChanged { focused = it.isFocused } else Modifier),
            shape = shape,
            elevation = null,
            border = if (remote && focused) BorderStroke(2.dp, colors.onPrimaryContainer) else null,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp,
                    color = colors.onSurfaceVariant)
                else Icon(painterResource(if (refresh) R.drawable.ic_action_refresh else R.drawable.ic_nav_search), null,
                    Modifier.size(18.dp))
                ActionLabel(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
