package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class SetupStep(@StringRes val heading: Int, @StringRes val description: Int) {
    Language(R.string.setup_app_language, 0),
    Extensions(R.string.nuvora_extensions, R.string.setup_extension_hint),
    ProviderLanguages(R.string.setup_provider_languages, R.string.setup_provider_languages_hint),
    Media(R.string.setup_media, R.string.setup_media_hint),
    Layout(R.string.setup_layout, R.string.setup_layout_hint),
}

@Composable
internal fun FirstRunSetup(
    settings: SettingsState,
    repository: SettingsRepository,
    providers: ProviderRepository,
    artwork: TmdbService,
    requestUpdatePermission: () -> Unit,
) {
    val installed by providers.installed.collectAsState()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var manageExtensions by rememberSaveable { mutableStateOf(false) }
    val step = SetupStep.entries[index]
    val nextFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    val languageOptions = remember { appLanguageOptions().sortedBy { it.first != "en" } }
    val appLanguageChoices = listOf("" to appStringResource(R.string.setup_system_default)) + languageOptions
    val context = LocalContext.current
    val assets = context.assets
    val presets = remember(assets) { setupRepositories(assets) }
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf<String?>(null) }
    val installStatus = remember { mutableStateMapOf<String, String>() }
    val scrollState = rememberScrollState()
    fun finish() {
        requestUpdatePermission()
        repository.completeSetup()
    }
    LaunchedEffect(step) { scrollState.scrollTo(0) }
    LaunchedEffect(step, remote, manageExtensions) {
        if (remote && !manageExtensions) {
            withFrameNanos { }
            nextFocus.requestFocus()
        }
    }
    LaunchedEffect(step) {
        if (step == SetupStep.Extensions) {
            try { providers.restore() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }
    BackHandler(manageExtensions || index > 0) {
        if (manageExtensions) manageExtensions = false else index--
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (manageExtensions) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TextButton(onClick = { manageExtensions = false }, modifier = Modifier.tvFocusHighlight()) {
                    Text(appStringResource(R.string.setup_back))
                }
                Box(Modifier.weight(1f)) { ProviderScreen(providers, artwork) }
            }
        } else {
            Column(
                Modifier.safeDrawingPadding().fillMaxSize().padding(horizontal = if (remote) 34.dp else 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().weight(1f)
                    .padding(top = 22.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NuvoraWordmark(18.dp)
                    LinearProgressIndicator(
                        progress = { (index + 1f) / SetupStep.entries.size },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(appStringResource(step.heading), style = MaterialTheme.typography.headlineMedium)
                    if (step.description != 0) {
                        Text(appStringResource(step.description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (step) {
                            SetupStep.Language -> appLanguageChoices.chunked(if (remote) 2 else 1).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { (code, label) ->
                                        Box(Modifier.weight(1f)) {
                                            SetupChoice(label, code == settings.language.orEmpty()) {
                                                repository.setLanguage(code.ifBlank { null })
                                            }
                                        }
                                    }
                                    if (remote && row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            SetupStep.Extensions -> {
                                presets.forEach { preset ->
                                    val installedNames = installed.filter {
                                        it.metadata.repository == preset.url && it.error == null
                                    }.map { it.metadata.internalName }.toSet()
                                    SetupRepositoryCard(
                                        preset, artwork, installedNames.containsAll(preset.plugins), downloading == null,
                                        installStatus[preset.url],
                                    ) {
                                        if (remote) nextFocus.requestFocus()
                                        downloading = preset.url
                                        scope.launch {
                                            try {
                                                val downloadingLabel = context.getString(R.string.setup_installing)
                                                installStatus[preset.url] = downloadingLabel
                                                val failures = downloadSetupRepository(providers, preset, installedNames) { done, total, name ->
                                                    installStatus[preset.url] = context.getString(R.string.setup_progress_format,
                                                        downloadingLabel, done, total, name)
                                                }
                                                installStatus[preset.url] = if (failures == 0) context.getString(R.string.setup_downloaded)
                                                else context.getString(R.string.setup_failure_format,
                                                    context.getString(R.string.setup_download_failed), failures)
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (failure: Exception) {
                                                installStatus[preset.url] = failure.message ?: context.getString(R.string.setup_download_failed)
                                            } finally {
                                                downloading = null
                                            }
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = { manageExtensions = true }, enabled = downloading == null,
                                    modifier = Modifier.tvFocusHighlight(),
                                ) { Text(appStringResource(R.string.setup_add_repository)) }
                            }
                            SetupStep.ProviderLanguages -> {
                                val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                                setupProviderLanguages.forEach { code ->
                                    val label = java.util.Locale.forLanguageTag(code).getDisplayLanguage(locale)
                                    val selected = code in settings.providerLanguages
                                    SetupChoice(label, selected, multiple = true) {
                                        repository.setProviderLanguages(if (selected) settings.providerLanguages - code else settings.providerLanguages + code)
                                    }
                                }
                            }
                            SetupStep.Media -> {
                                val selected = settings.setupMediaFilters
                                SetupChoice(appStringResource(R.string.setup_all), selected.isEmpty(), multiple = true) {
                                    repository.setSetupMediaFilters(emptySet())
                                }
                                CatalogSearchFilter.entries.filterNot { it == CatalogSearchFilter.All }.forEach { filter ->
                                    SetupChoice(filter.displayLabel(), filter in selected, multiple = true) {
                                        repository.setSetupMediaFilters(if (filter in selected) selected - filter else selected + filter)
                                    }
                                }
                            }
                            SetupStep.Layout -> BrowseLayout.entries.forEach { layout ->
                                SetupChoice(appStringResource(layout.labelResource), settings.browseLayout == layout) { repository.setBrowseLayout(layout) }
                            }
                        }
                    }
                }
                Row(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (index > 0) TextButton(onClick = { index-- }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_previous)) }
                    Spacer(Modifier.weight(1f))
                    if (step != SetupStep.Layout) {
                        TextButton(onClick = ::finish, enabled = downloading == null, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_skip)) }
                    }
                    Button(onClick = { if (step == SetupStep.Layout) finish() else index++ },
                        enabled = downloading == null || remote && step != SetupStep.Layout,
                        modifier = Modifier.focusRequester(nextFocus).tvFocusHighlight()) {
                        Text(appStringResource(if (step == SetupStep.Layout) R.string.setup_done else R.string.setup_next))
                    }
                }
            }
        }
    }

}

@Composable
private fun SetupChoice(label: String, selected: Boolean, multiple: Boolean = false, click: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tvFocusHighlight(shape)
            .selectable(selected, role = if (multiple) Role.Checkbox else Role.RadioButton, onClick = click)
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (multiple) Checkbox(selected, onCheckedChange = null) else RadioButton(selected, onClick = null)
            Text(label)
        }
    }
}

private val setupProviderLanguages = listOf("en", "hi", "ta", "te", "ml", "kn", "ja", "ko", "es", "fr", "ar")
