package com.devxrohan.nuvora

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ManagerHeading(title: String) {
    Text(title, Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
        style = MaterialTheme.typography.headlineMedium)
}

@Composable
internal fun ManagerIcon(icon: Int, description: String, enabled: Boolean = true, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.tvIconFocus()) {
        Icon(painterResource(icon), description, Modifier.size(21.dp))
    }
}

@Composable
internal fun ExtensionManagerCard(
    name: String, description: String, image: String?, artwork: TmdbService,
    open: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
) {
    val shape = MaterialTheme.shapes.large
    val card = if (open == null) Modifier else Modifier.tvFocusHighlight(shape).clickable(onClick = open)
    Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().then(card).heightIn(min = 70.dp).padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            ProviderBadge(name, image, artwork, Modifier.size(42.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            if (open != null) Icon(painterResource(R.drawable.ic_action_next), null, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun ProviderBadge(
    name: String, image: String?, artwork: TmdbService, modifier: Modifier = Modifier.size(34.dp),
    iconPadding: androidx.compose.ui.unit.Dp = 3.dp,
    fallbackIcon: Int? = null,
    linkIcons: LinkProviderIcons? = null,
) {
    val compact = fallbackIcon != null
    val bitmap by androidx.compose.runtime.key(image, artwork, compact, linkIcons) {
        androidx.compose.runtime.produceState(image?.let { linkIcons?.cached(it) }) {
            if (value == null) value = image?.let {
                if (compact) kotlinx.coroutines.delay(130)
                if (linkIcons != null && compact) linkIcons.load(it, artwork)
                else artwork.artwork(it, wide = false, providerIcon = true, compactIcon = compact)
            }
        }
    }
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        val icon = bitmap
        if (icon != null) androidx.compose.foundation.Image(
            icon.asImageBitmap(), null, Modifier.fillMaxSize().padding(iconPadding), contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        ) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (name.equals("Cinemeta", ignoreCase = true)) {
                Icon(painterResource(R.drawable.ic_action_play), null, Modifier.size(21.dp))
            } else if (fallbackIcon != null) {
                Icon(painterResource(fallbackIcon), null, Modifier.size(21.dp))
            } else Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
        }
    }
}
