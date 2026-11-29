package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lingjhf.vlc_player.NativePlaybackState

@Composable
internal fun PlayerSelectionDialog(
    sourcesMode: Boolean, data: PlayerPanelData, playbackState: NativePlaybackState,
    audioTracks: List<Pair<Int, String>>, subtitleTracks: List<Pair<Int, String>>,
    sidecarTracks: List<SidecarTrack>, selectedSidecar: SidecarTrack?,
    onFindMoreSources: (() -> Unit)?, onPickSource: (Int) -> Unit, onPickQuality: (Int?) -> Unit,
    onPickAudio: (Int) -> Unit, onPickSubtitle: (Int) -> Unit, onPickSidecar: (SidecarTrack) -> Unit,
    onOpenLocalSubtitle: () -> Unit, onSubtitleOptions: () -> Unit, onClose: () -> Unit,
) {
    val remote = usesTelevisionLayout()
    var source by remember { mutableIntStateOf(data.activeSource) }
    var audio by remember { mutableIntStateOf(playbackState.audioTrack) }
    var subtitle by remember { mutableIntStateOf(playbackState.subtitleTrack) }
    var subtitleChanged by remember { mutableStateOf(false) }
    var sidecar by remember { mutableStateOf(selectedSidecar) }
    var quality by remember { mutableStateOf(data.qualityPick) }
    val subtitleList = remember(source, data.activeSource, data.sources, sidecarTracks) {
        if (source == data.activeSource) sidecarTracks
        else (data.sources.getOrNull(source)?.playerSidecars().orEmpty() + sidecarTracks.filterNot { it.fromSource })
            .distinctBy(SidecarTrack::url)
    }
    val initialFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.90f).widthIn(max = 960.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(appStringResource(if (sourcesMode) R.string.ui_player_source_title else R.string.ui_player_tracks_title), style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth().heightIn(min = 104.dp, max = if (remote) 290.dp else 210.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(appStringResource(if (sourcesMode) R.string.app_text_sources else R.string.ui_player_video_title), style = MaterialTheme.typography.titleMedium)
                        LazyColumn {
                            if (sourcesMode) {
                                if (data.sources.isEmpty()) item { Text(appStringResource(R.string.app_text_looking_for_sources)) }
                                itemsIndexed(data.sources, key = { index, stream -> index.toString() + ":" + stream.url }) { index, stream ->
                                    val label = playerSourceLabel(stream)
                                    PlayerRadioRow(listOfNotNull(label.title, label.quality, label.size).joinToString(" · "),
                                        source == index) {
                                        if (source != index) {
                                            source = index
                                            subtitleChanged = false
                                            subtitle = if (index == data.activeSource) playbackState.subtitleTrack else -1
                                            sidecar = selectedSidecar?.takeIf { !it.fromSource || index == data.activeSource }
                                        }
                                    }
                                }
                                if (onFindMoreSources != null) item {
                                    TextButton(onClick = onFindMoreSources, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.ui_nuvora_find_more_sources)) }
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
                        LazyColumn {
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
                                item { TextButton(onClick = onOpenLocalSubtitle, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.app_text_load_subtitle_file)) } }
                                item { TextButton(onClick = onSubtitleOptions, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.app_text_subtitle_options)) } }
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
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onClose, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.nuvora_cancel)) }
                    Button(onClick = {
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
                    }, modifier = Modifier.focusRequester(initialFocus).tvFocusHighlight()) { Text(appStringResource(R.string.ui_sort_apply)) }
                }
            }
        }
        LaunchedEffect(remote) { if (remote) { withFrameNanos { }; initialFocus.requestFocus() } }
    }
}

@Composable
private fun PlayerRadioRow(label: String, selected: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).tvFocusHighlight(MaterialTheme.shapes.small)
        .selectable(selected, role = Role.RadioButton, onClick = pick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 8.dp))
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
