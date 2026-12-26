package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

private enum class HomeRowsSource(val label: String, val id: String) {
    Catalog("Catalog", "catalog"), Cloud("CloudStream", "cloud"), Nuvio("Nuvio", "nuvio"),
    Stremio("Stremio", "stremio"), Anime("Anime", "anime"),
}

@Composable
internal fun HomeRowsScreen(
    settings: SettingsState, repository: SettingsRepository, addons: List<InstalledAddon>,
    providers: List<ProviderRef>, artwork: TmdbService, currentCatalog: InstalledAddon? = null,
    studioRows: List<StudioShelf> = emptyList(), close: () -> Unit,
) {
    val remote = usesTelevisionLayout()
    var source by rememberSaveable { mutableStateOf(HomeRowsSource.Catalog) }
    var providerKey by rememberSaveable { mutableStateOf<String?>(null) }
    var addonKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectingSource by rememberSaveable { mutableStateOf(false) }
    var addingRows by rememberSaveable { mutableStateOf(false) }
    var layoutOpen by rememberSaveable { mutableStateOf(false) }
    var cards by remember { mutableStateOf(settings.homeCards) }
    var sourceToAdd by rememberSaveable { mutableStateOf<String?>(null) }
    var order by rememberSaveable { mutableStateOf(settings.homeRowOrder) }
    var hidden by rememberSaveable { mutableStateOf(settings.hiddenHomeRows) }
    var pinned by rememberSaveable { mutableStateOf(settings.extraHomeRows) }

    val cloudProviders = providers.filter(ProviderRef::hasHome)
    val catalogAddons = addons.filter { it.enabled && it.hasResource("catalog") }
    val cloud = cloudProviders.firstOrNull { it.key == providerKey } ?: cloudProviders.firstOrNull()
    val stremio = catalogAddons.firstOrNull { it.streamOrigin == addonKey } ?: catalogAddons.firstOrNull()
    val rowSources = remember(cloudProviders, catalogAddons, currentCatalog) {
        buildList {
            if (currentCatalog != null) add(HomeRowSource("tmdb", "TMDB", tmdbHomeOptions("catalog-tmdb:")))
            catalogAddons.filterNot { it.streamOrigin == currentCatalog?.streamOrigin }.forEach { addon ->
                val rows = addonHomeOptions(addon, replacement = true)
                if (rows.isNotEmpty()) add(HomeRowSource("catalog:${addon.streamOrigin}", addon.name, rows))
            }
            cloudProviders.forEach { provider ->
                add(HomeRowSource("cloud:${provider.key}", provider.name, cloudHomeOptions(provider, showProvider = false)))
            }
        }
    }
    val own = when (source) {
        HomeRowsSource.Catalog -> currentCatalog?.let { addonHomeOptions(it, replacement = true) } ?: tmdbHomeOptions("")
        HomeRowsSource.Cloud -> cloud?.let { cloudHomeOptions(it, showProvider = false) }.orEmpty()
        HomeRowsSource.Nuvio -> tmdbHomeOptions("nuvio:")
        HomeRowsSource.Stremio -> stremio?.let { addonHomeOptions(it, replacement = false) }.orEmpty()
        HomeRowsSource.Anime -> AnimeShelf.entries.filterNot { it == AnimeShelf.Trending }
            .map { SearchProviderOption("anime:${it.name}", it.title, null) }
    }
    val pinnedRows = if (source == HomeRowsSource.Catalog) rowSources.flatMap { group ->
        group.rows.filter { it.key in pinned }.map { row ->
            if (row.name == group.name) row else row.copy(name = "${group.name} · ${row.name}")
        }
    } else emptyList()
    val options = own + pinnedRows
    val ownKeys = own.mapTo(hashSetOf(), SearchProviderOption::key)
    val pinnedKeys = pinnedRows.mapTo(hashSetOf(), SearchProviderOption::key)
    val visibleKeys = ownKeys - hidden + pinnedKeys
    val title = when (source) {
        HomeRowsSource.Catalog -> currentCatalog?.name ?: "TMDB"
        HomeRowsSource.Cloud -> cloud?.name ?: source.label
        HomeRowsSource.Stremio -> stremio?.name ?: source.label
        else -> source.label
    }
    val selectable = when (source) {
        HomeRowsSource.Cloud -> cloudProviders.map { it.key to it.name }
        HomeRowsSource.Stremio -> catalogAddons.map { it.streamOrigin to it.name }
        else -> emptyList()
    }

    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 820.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(HomeRowsSource.entries, key = { it.name }) { option ->
                    CatalogChoiceChip(source == option, { source = option }, label = { ActionLabel(appTranslatedText(option.label)) })
                }
            }
            HomeRowsHeader(
                title, visibleKeys.size, options.size, cards,
                chooseSource = if (selectable.size > 1) ({ selectingSource = true }) else null,
                changeStyle = { layoutOpen = true },
                addRows = if (source == HomeRowsSource.Catalog && rowSources.isNotEmpty()) ({ addingRows = true }) else null,
            )
            if (options.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(appTranslatedText("No rows available"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else key(source, title) {
                SearchProviderOptions(options, order, { order = it }, visibleKeys, { next ->
                    val enabled = next ?: (ownKeys + pinnedKeys)
                    hidden = (hidden - ownKeys) + (ownKeys - enabled)
                    pinned = pinned - (pinnedKeys - enabled)
                }, artwork, remote, haptics = true, decoratedRows = true,
                    listModifier = Modifier.weight(1f).fillMaxWidth())
            }
            val endSpace = LocalFloatingNavEndSpace.current
            val footerInsets = if (endSpace > 0.dp) Modifier.padding(bottom = endSpace) else Modifier.navigationBarsPadding()
            Row(Modifier.fillMaxWidth().then(footerInsets).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close, modifier = Modifier.tvFocusHighlight(CircleShape)) { ActionLabel(appTranslatedText("Cancel")) }
                Button(onClick = {
                    repository.saveHomeCustomization(order, hidden, pinned, cards)
                    close()
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFocusHighlight(CircleShape)) { ActionLabel(appTranslatedText("Save rows")) }
            }
        }
    }

    if (selectingSource) {
        ChoiceDialog(appTranslatedText("Choose provider"), selectable, if (source == HomeRowsSource.Cloud) cloud?.key.orEmpty()
            else stremio?.streamOrigin.orEmpty(), close = { selectingSource = false }) {
            if (source == HomeRowsSource.Cloud) providerKey = it else addonKey = it
        }
    }
    if (addingRows) {
        val target = rowSources.firstOrNull { it.key == sourceToAdd } ?: rowSources.firstOrNull()
        if (target != null) {
            val keys = target.rows.mapTo(hashSetOf(), SearchProviderOption::key)
            AlertDialog(onDismissRequest = { addingRows = false }, title = { Text(appStringResource(R.string.add_home_rows)) }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(rowSources, key = HomeRowSource::key) { group ->
                            CatalogChoiceChip(group.key == target.key, { sourceToAdd = group.key },
                                label = { ActionLabel(group.name, Modifier.widthIn(max = 140.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                    key(target.key) {
                        SearchProviderOptions(target.rows, order, null, pinned.intersect(keys), { next ->
                            pinned = pinned - keys + (next ?: keys)
                        }, artwork, remote, decoratedRows = true)
                    }
                }
            }, confirmButton = { DialogActionButton(onClick = { addingRows = false }) { ActionLabel(appTranslatedText("Done")) } })
        }
    }
    if (layoutOpen) {
        val group = when (source) {
            HomeRowsSource.Cloud -> cloud?.let { "provider:${it.key}" to it.name }
            HomeRowsSource.Stremio -> stremio?.let { "catalog:${it.streamOrigin}" to it.name }
            HomeRowsSource.Catalog -> currentCatalog?.let { "catalog:${it.streamOrigin}" to it.name }
            else -> null
        }
        val targets = listOfNotNull("service:${source.id}" to appTranslatedText("All ${source.label} rows"), group) +
            options.map { it.key to it.name } + when (source) {
                HomeRowsSource.Catalog -> studioRows.map { it.homeKey to it.name } + listOf("home:for-you" to "For You")
                HomeRowsSource.Anime -> listOf("anime:Trending" to AnimeShelf.Trending.title)
                else -> emptyList()
            }
        HomeCardLayoutDialog(cards, targets, { cards = it }) { layoutOpen = false }
    }
}

@Composable
private fun HomeRowsHeader(
    title: String, visible: Int, total: Int, cards: HomeCardPreferences,
    chooseSource: (() -> Unit)?, changeStyle: () -> Unit, addRows: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Surface(shape = shape, color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(appTranslatedFormat("%1\$s of %2\$s rows visible", visible, total),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (chooseSource != null) {
                    IconButton(onClick = chooseSource, modifier = Modifier.tvIconFocus()) {
                        Icon(painterResource(R.drawable.ic_action_chevron), appTranslatedText("Choose provider"))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                val actionShape = RoundedCornerShape(14.dp)
                Surface(onClick = changeStyle, modifier = (if (addRows == null) Modifier.widthIn(max = 168.dp)
                    else Modifier.weight(1f).height(54.dp)).tvFocusHighlight(actionShape),
                    shape = actionShape, color = colors.surfaceContainerHighest,
                    border = BorderStroke(1.dp, colors.outlineVariant)) {
                    Row(Modifier.heightIn(min = 42.dp).then(if (addRows != null) Modifier.fillMaxHeight() else Modifier).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        val wide = cards.orientation == HomeCardOrientation.Landscape
                        Box(Modifier.width(if (wide) 23.dp else 15.dp).height(if (wide) 14.dp else 22.dp)
                            .background(colors.primary, RoundedCornerShape((cards.radius / 4).coerceIn(0, 6).dp)))
                        Text(appTranslatedText("Card style"), style = MaterialTheme.typography.labelLarge, maxLines = 2)
                    }
                }
                if (addRows != null) {
                    Surface(onClick = addRows, modifier = Modifier.weight(1f).height(54.dp).tvFocusHighlight(actionShape),
                        shape = actionShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                        Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Icon(painterResource(R.drawable.ic_action_plus), null, Modifier.size(17.dp))
                            Text(appStringResource(R.string.add_home_rows), style = MaterialTheme.typography.labelLarge, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

private data class HomeRowSource(val key: String, val name: String, val rows: List<SearchProviderOption>)

private fun tmdbHomeOptions(prefix: String) = ExploreShelf.entries.filterNot { it == ExploreShelf.Hero }
    .map { SearchProviderOption("$prefix${it.name}", it.label, null) }

private fun cloudHomeOptions(provider: ProviderRef, showProvider: Boolean) =
    provider.homeSections.distinct().ifEmpty { listOf(provider.name) }.map { section ->
        val name = if (showProvider && section != provider.name) "${provider.name} · $section" else section
        SearchProviderOption(providerHomeRowKey(provider, section.takeIf { provider.homeSections.isNotEmpty() }), name, provider.iconUrl)
    }

private fun addonHomeOptions(addon: InstalledAddon, replacement: Boolean) =
    addon.catalogs.filter { it.requiredOptions.isEmpty() }.map { row ->
        val key = addon.catalogKey(row).let { if (replacement) "catalog-home:$it" else it }
        SearchProviderOption(key, CatalogRow(addon, row).title, addon.streamIcon())
    }.distinctBy(SearchProviderOption::key)
