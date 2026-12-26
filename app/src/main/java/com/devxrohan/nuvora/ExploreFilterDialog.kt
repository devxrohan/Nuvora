package com.devxrohan.nuvora


import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.time.Year
import java.util.Locale

private enum class FilterTab(val label: String) { Language("Language"), Genre("Genre"), Year("Year"), Rating("Rating") }

@Composable
internal fun ExploreFilterOptions(
    catalog: TmdbService,
    apiKey: String,
    kind: String,
    language: String,
    filters: ExploreFilters,
    setLanguage: (String) -> Unit,
    change: (ExploreFilters) -> Unit,
    showCatalogChoices: Boolean = false,
) {
    var tab by rememberSaveable { mutableStateOf(FilterTab.Language.name) }
    var genreRetry by remember { mutableIntStateOf(0) }
    var genres by remember(apiKey, kind, language, genreRetry) { mutableStateOf<List<TmdbGenre>?>(null) }
    var genreError by remember(apiKey, kind, language, genreRetry) { mutableStateOf<String?>(null) }
    LaunchedEffect(apiKey, kind, language, tab, genreRetry) {
        if (tab != FilterTab.Genre.name || genres != null) return@LaunchedEffect
        try {
            genres = catalog.genres(kind, apiKey, language)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            genreError = catalogErrorMessage(error, "Couldn't load genres.")
        }
    }

    val homeCatalogs = LocalHomeCatalogChoices.current.takeIf { showCatalogChoices }
    val remote = usesTelevisionLayout()
    val optionsFocus = remember { FocusRequester() }
    val activeTabFocus = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).focusGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (homeCatalogs != null) {
                CatalogChoiceChip(tab == "Catalog", { tab = "Catalog" }, label = { ActionLabel(appStringResource(R.string.catalog_home_source)) },
                    modifier = if (remote) Modifier.focusProperties { down = optionsFocus } else Modifier)
            }
            FilterTab.entries.forEach { option ->
                CatalogChoiceChip(tab == option.name, { tab = option.name }, label = { ActionLabel(option.label) },
                    modifier = Modifier
                        .then(if (option == FilterTab.Language) LocalCatalogFilterEntry.current else Modifier)
                        .then(if (remote && tab == option.name) Modifier.focusRequester(activeTabFocus) else Modifier)
                        .then(if (remote) Modifier.focusProperties { down = optionsFocus } else Modifier))
            }
        }
        if (tab == "Catalog" && homeCatalogs != null) {
            ExploreInlineChoices(homeCatalogs.entries, homeCatalogs.selected,
                modifier = if (remote) Modifier.focusRequester(optionsFocus) else Modifier, choose = homeCatalogs.select)
            return@Column
        }
        val option = FilterTab.entries.firstOrNull { it.name == tab } ?: FilterTab.Language
        val choices: List<Pair<String, String>> = when (option) {
            FilterTab.Language -> exploreLocales.map { code ->
                val locale = Locale.forLanguageTag(code)
                code to locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
            }
            FilterTab.Genre -> listOf("" to "All genres") + genres.orEmpty().map { it.id.toString() to it.name }
            FilterTab.Year -> listOf("" to "All years") + List(50) { offset ->
                val year = (Year.now().value - offset).toString()
                year to year
            }
            FilterTab.Rating -> listOf("" to "Any rating") + (5..9).map { it.toString() to "$it+ stars" }
        }
        val selected = when (option) {
            FilterTab.Language -> language
            FilterTab.Genre -> filters.genreId?.toString().orEmpty()
            FilterTab.Year -> filters.year?.toString().orEmpty()
            FilterTab.Rating -> filters.rating?.toString().orEmpty()
        }
        key(option) {
            val choose: (String) -> Unit = { value ->
                when (option) {
                    FilterTab.Language -> setLanguage(value)
                    FilterTab.Genre -> change(filters.copy(genreId = value.toIntOrNull()))
                    FilterTab.Year -> change(filters.copy(year = value.toIntOrNull()))
                    FilterTab.Rating -> change(filters.copy(rating = value.toIntOrNull()))
                }
            }
            if (option == FilterTab.Year) {
                YearChoices(choices, selected, optionsFocus.takeIf { remote }, activeTabFocus.takeIf { remote }, choose)
            } else {
                val selectedIndex = choices.indexOfFirst { it.first == selected }.coerceAtLeast(0)
                val list = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
                LazyColumn(Modifier.heightIn(max = 320.dp).focusGroup(), state = list) {
                    if (option == FilterTab.Genre && genres == null) item {
                        val error = genreError
                        if (error != null) TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = { genreRetry++ }) { ActionLabel(appTranslatedFormat("%1\$s Retry", error)) }
                        else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { AppLoadingIndicator() }
                    }
                    items(choices.size, key = { choices[it].first }) { index ->
                        val (value, label) = choices[index]
                        val checked = value == selected
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .then(if (remote && index == list.firstVisibleItemIndex) Modifier.focusRequester(optionsFocus) else Modifier)
                                .then(if (remote && index == 0) Modifier.focusProperties { up = activeTabFocus } else Modifier)
                                .tvFocusHighlight(MaterialTheme.shapes.small)
                                .selectable(checked, role = Role.RadioButton) { choose(value) }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = checked, onClick = null)
                            Text(label)
                        }
                    }
                }
            }
        }
        TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = { change(ExploreFilters()); setLanguage("en-US") }) { ActionLabel(appStringResource(R.string.app_text_clear_all)) }
    }
}

@Composable
internal fun YearChoices(
    choices: List<Pair<String, String>>, selected: String,
    entry: FocusRequester? = null, up: FocusRequester? = null, choose: (String) -> Unit,
) {
    val index = choices.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = index)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(74.dp),
        state = state,
        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(choices.size, key = { choices[it].first }) { position ->
            val (value, label) = choices[position]
            val checked = value == selected
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (entry != null && position == state.firstVisibleItemIndex) Modifier.focusRequester(entry) else Modifier)
                    .then(if (position == 0 && up != null) Modifier.focusProperties { this.up = up } else Modifier)
                    .background(if (checked) colors.secondaryContainer else colors.surfaceContainerHigh, MaterialTheme.shapes.small)
                    .tvFocusHighlight(MaterialTheme.shapes.small)
                    .selectable(checked, role = Role.RadioButton) { choose(value) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (checked) colors.onSecondaryContainer else colors.onSurface)
            }
        }
    }
}

@Composable
internal fun ExploreInlineChoices(
    choices: List<Pair<String, String>>, selected: String, modifier: Modifier = Modifier, choose: (String) -> Unit,
) {
    val index = choices.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LazyColumn(modifier.fillMaxWidth().heightIn(max = 260.dp).focusGroup(), state = state) {
        items(choices, key = { it.first }) { (value, label) ->
            val checked = value == selected
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).tvFocusHighlight(MaterialTheme.shapes.small)
                .selectable(checked, role = Role.RadioButton) { choose(value) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RadioButton(selected = checked, onClick = null)
                Text(label)
            }
        }
    }
}

private val exploreLocales = listOf(
    "en-US", "ar-SA", "ar-AE", "as-IN", "az-AZ", "be-BY", "bg-BG", "bn-IN", "cs-CZ", "de-DE", "el-GR",
    "es-ES", "fr-FR", "gu-IN", "he-IL", "hi-IN", "hr-HR", "hu-HU", "id-ID", "it-IT", "ja-JP", "kn-IN",
    "ko-KR", "lv-LV", "mk-MK", "ml-IN", "mr-IN", "nl-NL", "pa-IN", "pl-PL", "pt-PT", "pt-BR", "ro-RO",
    "ru-RU", "sv-SE", "ta-IN", "te-IN", "tr-TR", "uk-UA", "ur-PK", "vi-VN", "zh-CN", "zh-TW",
)
