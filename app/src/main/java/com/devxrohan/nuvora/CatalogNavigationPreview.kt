package com.devxrohan.nuvora

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

internal val LocalPreviewCatalogPicker = compositionLocalOf<((ExploreMode) -> Unit)?> { null }
internal val LocalPreviewProviderHome = compositionLocalOf<(() -> Unit)?> { null }
internal val LocalProviderWindowOpen = compositionLocalOf { false }
internal val LocalHomeSourcePicker = compositionLocalOf<HomeSourcePicker?> { null }
internal data class HomeCatalogChoices(
    val selected: String, val entries: List<Pair<String, String>>, val select: (String) -> Unit,
)
internal val LocalHomeCatalogChoices = compositionLocalOf<HomeCatalogChoices?> { null }

internal val LocalCatalogSearchRoute = compositionLocalOf { false }
internal val LocalCatalogOnlyHome = compositionLocalOf { false }
internal val LocalHomeCatalogName = compositionLocalOf { "TMDB" }
internal val LocalCatalogContinueWatching = compositionLocalOf<(@Composable () -> Unit)?> { null }

@OptIn(ExperimentalMaterial3Api::class)
internal class HomeSourcePicker(
    val open: Boolean,
    val setOpen: (Boolean) -> Unit,
    val sheetState: SheetState,
    val select: (ExploreMode?) -> Unit,
)

internal val LocalCatalogFilterEntry = compositionLocalOf<Modifier> { Modifier }

@Composable
internal fun HomeSourceTabs(
    selected: ExploreMode?, select: (ExploreMode?) -> Unit,
    selectedFocus: FocusRequester? = null, filterFocus: FocusRequester? = null,
) {
    val tabs = listOf(null to "CloudStream", ExploreMode.nuvio to "Nuvio",
        ExploreMode.stremio to "Stremio", ExploreMode.movies to LocalHomeCatalogName.current, ExploreMode.anime to "Anime")
    val focus = selectedFocus ?: remember { FocusRequester() }
    val television = usesTelevisionLayout()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var initialized by remember(selected) { mutableStateOf(false) }
    LaunchedEffect(selected, television, windowFocused) {
        if (television && windowFocused && !initialized) {
            withFrameNanos { }
            initialized = focus.requestFocus()
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tabs.forEach { (mode, name) ->
            CatalogChoiceChip(mode == selected, { select(mode) }, label = { ActionLabel(name, Modifier.widthIn(max = 112.dp), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                modifier = Modifier
                    .then(if (mode == selected) Modifier.focusRequester(focus) else Modifier)
                    .then(if (television && filterFocus != null) Modifier.focusProperties { down = filterFocus } else Modifier))
        }
    }
}
internal val previewCatalogs = listOf(
    ExploreMode.movies to "TMDB",
    ExploreMode.anime to "Anime",
    ExploreMode.stremio to "Stremio",
    ExploreMode.nuvio to "Nuvio",
)

@Composable
internal fun PreviewCatalogChips(
    selected: ExploreMode? = null,
    providers: (() -> Unit)? = null,
    pick: (ExploreMode) -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (providers != null) CatalogChoiceChip(selected == null, providers, label = { ActionLabel(appTranslatedText("Providers")) })
        previewCatalogs.forEach { (mode, title) ->
            CatalogChoiceChip(selected == mode, { pick(mode) }, label = { ActionLabel(title) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PreviewCatalogButton(pick: (ExploreMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.tvIconFocus()) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nav_explore), appStringResource(R.string.ui_label_d99c226d02cb))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(appTranslatedText("Catalogs")) },
        text = { PreviewCatalogChips { mode -> open = false; pick(mode) } },
        confirmButton = { DialogActionButton({ open = false }) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
    )
}
