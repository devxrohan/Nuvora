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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.lingjhf.vlc_player.NativePlaybackState

private data class PlayerSourceSection(val quality: String?, val entries: List<IndexedValue<StreamResult>>)

@Composable
internal fun PlayerSelectionDialog(
    sourcesMode: Boolean, data: PlayerPanelData, playbackState: NativePlaybackState, artwork: TmdbService,
    qualityFilter: QualityFilterMode, audioLanguage: String,
    audioTracks: List<Pair<Int, String>>, subtitleTracks: List<Pair<Int, String>>,
    sidecarTracks: List<SidecarTrack>, selectedSidecar: SidecarTrack?,
    onFindMoreSources: (() -> Unit)?, loadingAdditionalSources: Boolean = false, onPickSource: (Int) -> Unit, onPickQuality: (Int?) -> Unit,
    onPickAudio: (Int) -> Unit, onPickSubtitle: (Int) -> Unit, onPickSidecar: (SidecarTrack) -> Unit,
    onOpenLocalSubtitle: () -> Unit, onSearchSubtitles: () -> Unit, onClose: () -> Unit,
    subtitleSettings: @Composable (Modifier) -> Unit,
) {
    val remote = usesTelevisionLayout()
    var source by remember { mutableIntStateOf(data.activeSource) }
    var audio by remember { mutableIntStateOf(playbackState.audioTrack) }
    var subtitle by remember { mutableIntStateOf(playbackState.subtitleTrack) }
    var subtitleChanged by remember { mutableStateOf(false) }
    var sidecar by remember { mutableStateOf(selectedSidecar) }
    var quality by remember { mutableStateOf(data.qualityPick) }
    var providerFilter by remember { mutableStateOf<String?>(null) }
    val catalogQuality = data.catalogQuality
    val groupedQuality = catalogQuality ?: data.addonLinkQuality
    val sourceFilters = remember(sourcesMode, data.sources, catalogQuality) {
        when {
            !sourcesMode -> emptyMap()
            catalogQuality != null -> CatalogSource.entries.associate { it.name to it.label }
            else -> data.sources.distinctBy(StreamResult::linkProviderKey)
                .associate { it.linkProviderKey() to it.providerName }
        }
    }
    val sourceScroll = rememberLazyListState()
    val sections = if (sourcesMode && groupedQuality != null) {
        val grouped by rememberLinkPresentation(
            identity = listOf(data.currentEpisode?.url, providerFilter, groupedQuality, qualityFilter, audioLanguage),
            input = data.sources,
            initial = emptyList<PlayerSourceSection>(),
            deferWhileScrolling = sourceScroll,
        ) { streams ->
            val visible = streams.withIndex().filter { (_, stream) ->
                providerFilter == null || (if (catalogQuality != null) stream.catalogSource().name else stream.linkProviderKey()) == providerFilter
            }
            val indices = visible.associate { it.value.sourceChoiceKey() to it.index }
            val ordered = orderDiscoverySources(visible.map { it.value }, groupedQuality, qualityFilter, audioLanguage)
            groupDiscoveryLinks(ordered, audioLanguage).map { section ->
                val entries = section.streams.groupBy(StreamResult::linkProviderKey).values.flatMap { provider ->
                    provider.map { stream -> IndexedValue(indices.getValue(stream.sourceChoiceKey()), stream) }
                }
                PlayerSourceSection(section.quality, entries)
            }
        }
        grouped
    } else remember(sourcesMode, data.sources, providerFilter) {
        if (!sourcesMode) emptyList() else listOf(PlayerSourceSection(null, data.sources.withIndex().filter { (_, stream) ->
            providerFilter == null || stream.linkProviderKey() == providerFilter
        }))
    }
    val subtitleList = remember(source, data.activeSource, data.sources, sidecarTracks) {
        if (source == data.activeSource) sidecarTracks
        else (data.sources.getOrNull(source)?.playerSidecars().orEmpty() + sidecarTracks.filterNot { it.fromSource })
            .distinctBy(SidecarTrack::url)
    }
    val initialFocus = remember { FocusRequester() }
    val settingsBackFocus = remember { FocusRequester() }
    val settingsButtonFocus = remember { FocusRequester() }
    val subtitleScroll = rememberLazyListState()
    var showSubtitleSettings by remember { mutableStateOf(false) }
    var restoreSettingsButton by remember { mutableStateOf(false) }
    fun closeSettings() { showSubtitleSettings = false; restoreSettingsButton = true }

    val dismiss = { if (showSubtitleSettings) closeSettings() else onClose() }
    BackHandler(onBack = dismiss)
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        entered = true
    }
    val scrimAlpha by animateFloatAsState(if (entered) .32f else 0f, tween(170), label = "Player options scrim")
    val panelTitle = appStringResource(if (sourcesMode) R.string.ui_player_source_title else R.string.ui_player_tracks_title)
    val overlay = Modifier.graphicsLayer {
        alpha = (scrimAlpha / .32f).coerceIn(0f, 1f)
    }.pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent() }
    }.focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
        .semantics { paneTitle = panelTitle }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = scrimAlpha))
            .focusProperties { canFocus = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = dismiss))
        if (showSubtitleSettings) {
            Surface(Modifier.widthIn(max = 620.dp).fillMaxWidth(.90f).then(overlay), shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PlayerIcon(R.drawable.ic_player_back, appStringResource(R.string.setup_previous),
                            modifier = Modifier.focusRequester(settingsBackFocus), onClick = ::closeSettings)
                        Text(appStringResource(R.string.app_text_subtitle_settings), style = MaterialTheme.typography.titleLarge)
                    }
                    HorizontalDivider()
                    subtitleSettings(Modifier.fillMaxWidth().heightIn(max = if (remote) 340.dp else 220.dp))
                }
            }
            LaunchedEffect(remote) {
                if (remote) {
                    withFrameNanos { }
                    settingsBackFocus.requestFocus()
                }
            }
            return@Box
        }
        Surface(Modifier.widthIn(max = 960.dp).fillMaxWidth(.90f).then(overlay), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(appStringResource(if (sourcesMode) R.string.ui_player_source_title else R.string.ui_player_tracks_title), style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth().heightIn(min = 104.dp, max = if (remote) 290.dp else 210.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        if (!sourcesMode) Text(appStringResource(R.string.ui_player_video_title), style = MaterialTheme.typography.titleMedium)
                        if (sourcesMode && sourceFilters.size > 1) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    FilterChip(providerFilter == null, onClick = { providerFilter = null },
                                        label = { ActionLabel(appStringResource(R.string.source_discovery_all_sources)) }, modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                                items(sourceFilters.keys.toList(), key = { it }) { provider ->
                                    FilterChip(providerFilter == provider, onClick = { providerFilter = provider },
                                        label = { ActionLabel(sourceFilters.getValue(provider)) },
                                        modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                            }
                        }
                        LazyColumn(state = sourceScroll) {
                            if (sourcesMode) {
                                if (data.sources.isEmpty()) item { Text(appStringResource(R.string.app_text_looking_for_sources)) }
                                for (section in sections) {
                                    section.quality?.let { quality ->
                                        item(key = "quality-$quality", contentType = "source-quality") {
                                            Text(quality, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    items(section.entries, key = { entry -> "${entry.index}:${entry.value.url}" },
                                        contentType = { "source" }) { (index, stream) ->
                                        val label = playerSourceLabel(stream)
                                        PlayerRadioRow(label.title, source == index,
                                            badges = { StreamFormatBadges(stream, artwork, size = label.size) }) {
                                            if (source != index) {
                                                source = index
                                                subtitleChanged = false
                                                subtitle = if (index == data.activeSource) playbackState.subtitleTrack else -1
                                                sidecar = selectedSidecar?.takeIf { !it.fromSource || index == data.activeSource }
                                            }
                                        }
                                    }
                                }
                                if (loadingAdditionalSources) item {
                                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
                                }
                                if (onFindMoreSources != null) item {
                                    DialogActionButton(onClick = onFindMoreSources) { ActionLabel(appStringResource(R.string.ui_nuvora_find_more_sources)) }
                                }
                            } else {
                                item {
                                    val height = playbackState.videoHeight
                                    PlayerRadioRow(if (height > 0) "Auto · ${hlsQualityLabel(height)}" else "Auto", quality == null) { quality = null }
                                }
                                items(data.qualityLadder, key = { it }) { height ->
                                    PlayerRadioRow(hlsQualityLabel(height), quality == height) { quality = height }
                                }
                            }
                        }
                    }
                    VerticalDivider()
                    Column(Modifier.weight(1f)) {
                        Text(appStringResource(if (sourcesMode) R.string.ui_player_subtitles_title else R.string.ui_player_audio_title), style = MaterialTheme.typography.titleMedium)
                        LazyColumn(state = subtitleScroll) {
                            if (sourcesMode) {
                                item {
                                    PlayerRadioRow("Off", sidecar == null && subtitle < 0) {
                                        subtitleChanged = true
                                        sidecar = null
                                        subtitle = -1
                                    }
                                }
                                items(subtitleTracks.takeIf { source == data.activeSource }.orEmpty(), key = { it.first }) { (id, label) ->
                                    PlayerRadioRow(label, sidecar == null && subtitle == id) {
                                        subtitleChanged = true
                                        sidecar = null
                                        subtitle = id
                                    }
                                }
                                items(subtitleList, key = SidecarTrack::url) { track ->
                                    PlayerRadioRow(track.label.ifBlank { "Subtitle file" }, sidecar == track) {
                                        subtitleChanged = true
                                        sidecar = track
                                    }
                                }
                                item {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        DialogActionButton(onClick = onOpenLocalSubtitle, modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
                                            ActionLabel(appStringResource(R.string.app_text_load_subtitle_file),
                                                style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                        DialogActionButton(onClick = { showSubtitleSettings = true },
                                            modifier = Modifier.weight(1f).focusRequester(settingsButtonFocus),
                                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
                                            ActionLabel(appStringResource(R.string.app_text_subtitle_settings),
                                                style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                    }
                                }
                                item {
                                    DialogActionButton(onClick = onSearchSubtitles, modifier = Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
                                        ActionLabel(appStringResource(R.string.app_text_search_subtitles_online),
                                            style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                }
                            } else {
                                if (audioTracks.none { it.first >= 0 }) item { Text(appStringResource(R.string.app_text_no_audio_tracks_reported)) }
                                items(audioTracks.filter { it.first >= 0 }, key = { it.first }) { (id, label) ->
                                    PlayerRadioRow(label, audio == id) { audio = id }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                ActionFlow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogActionButton(onClick = onClose) { ActionLabel(appStringResource(R.string.nuvora_cancel)) }
                    DialogActionButton(onClick = {
                        if (sourcesMode) {
                            val picked = sidecar
                            if (subtitleChanged) {
                                if (picked != null) onPickSidecar(picked) else onPickSubtitle(subtitle)
                            }
                            if (source >= 0 && source != data.activeSource) onPickSource(source) else onClose()
                        } else {
                            if (audio >= 0 && audio != playbackState.audioTrack) onPickAudio(audio)
                            if (quality != data.qualityPick) onPickQuality(quality) else onClose()
                        }
                    }, modifier = Modifier.focusRequester(initialFocus)) { ActionLabel(appStringResource(R.string.ui_sort_apply)) }
                }
            }
        }
        LaunchedEffect(remote, restoreSettingsButton) {
            if (remote) {
                withFrameNanos { }
                if (restoreSettingsButton) {
                    if (!runCatching { settingsButtonFocus.requestFocus() }.getOrDefault(false)) initialFocus.requestFocus()
                } else initialFocus.requestFocus()
            }
        }
    }
}

@Composable
private fun PlayerRadioRow(label: String, selected: Boolean, badges: (@Composable () -> Unit)? = null, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).tvFocusHighlight(MaterialTheme.shapes.small)
        .selectable(selected, role = Role.RadioButton, onClick = pick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            badges?.invoke()
        }
    }
}
