package com.devxrohan.nuvora

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AiStudioScreen(
    studio: AiStudio, store: AiStudioStore, artwork: TmdbService, tmdbKey: String,
    library: StudioLibrary, bookmarks: List<MediaItem>, saveToWatchlist: (MediaItem, Boolean) -> Unit,
    initialShelfId: String? = null, openSettings: () -> Unit, openTitle: (TmdbTitle) -> Unit,
) {
    val options by store.settings.collectAsState()
    val shelves by store.shelves.collectAsState()
    val draft by store.draft.collectAsState()
    val scope = rememberCoroutineScope()
    val notice by studio.notice.collectAsState()
    var prompt by rememberSaveable { mutableStateOf("") }
    var similar by rememberSaveable { mutableStateOf("") }
    var person by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(StudioMode.Prompt) }
    var genre by rememberSaveable { mutableStateOf(StudioGenre.SciFi) }
    var format by rememberSaveable { mutableStateOf(StudioFormat.Mixed) }
    var count by rememberSaveable { mutableIntStateOf(draft?.request?.count ?: 8) }
    var selectedId by rememberSaveable(initialShelfId) { mutableStateOf(initialShelfId) }
    var delete by remember { mutableStateOf<StudioShelf?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val input = when (mode) {
        StudioMode.Prompt -> prompt
        StudioMode.Similar -> similar
        StudioMode.Person -> person
        else -> ""
    }
    val hasInput = mode in setOf(StudioMode.Prompt, StudioMode.Similar, StudioMode.Person)
    val changeInput: (String) -> Unit = { value ->
        when (mode) {
            StudioMode.Prompt -> prompt = value.take(600)
            StudioMode.Similar -> similar = value.take(160)
            StudioMode.Person -> person = value.take(120)
            else -> Unit
        }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        if (reply.resultCode == Activity.RESULT_OK) {
            reply.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.trim()?.takeIf(String::isNotBlank)?.let(changeInput)
        }
    }
    val selected = shelves.firstOrNull { it.id == selectedId } ?: draft
    val list = rememberLazyListState()
    val editFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    var editingOnTv by remember(mode) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(editingOnTv) {
        if (editingOnTv) {
            withFrameNanos { }
            keyboard?.show()
        }
    }
    var editingRequest by rememberSaveable { mutableStateOf(draft == null && initialShelfId == null) }

    LaunchedEffect(editingRequest, selected?.id) {
        if (!editingRequest && selected != null) {
            if (list.firstVisibleItemIndex > 1) list.scrollToItem(0)
            if (remote) {
                withFrameNanos { }
                runCatching { editFocus.requestFocus() }
            }
        }
    }
    val savedKeys = remember(bookmarks) { bookmarks.mapTo(hashSetOf(), MediaItem::url) }

    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "AI Studio couldn't finish the request." }
            finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 850.dp).fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = navigationEndPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(key = "composer", contentType = "composer") {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                                Icon(painterResource(R.drawable.ic_ai_studio), null, Modifier.padding(12.dp).size(26.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(appTranslatedText(if (editingRequest) "What do you feel like watching?" else "Your recommendations"),
                                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = openSettings, modifier = Modifier.tvIconFocus()) { Icon(painterResource(R.drawable.ic_nav_settings_gear), appTranslatedText("AI settings")) }
                        }
                        if (!editingRequest && selected != null) {
                            FilledTonalButton(onClick = { editingRequest = true }, modifier = Modifier.focusRequester(editFocus).tvFocusHighlight(CircleShape)) {
                                ActionLabel(appTranslatedText("Edit request"))
                            }
                        }
                        AnimatedVisibility(editingRequest || selected == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!hasTmdbCatalog(tmdbKey)) Text(appTranslatedText("Set up the TMDB catalog in Accounts."))
                        StudioModes(mode, enabled = !busy, select = { mode = it })
                        if (mode == StudioMode.Prompt) Text(
                            if (options.provider != StudioProvider.Catalog && options.configured) appTranslatedText(options.provider.label)
                            else appStringResource(R.string.ui_label_f22a06ed0d64),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (mode == StudioMode.Genre) StudioGenres(genre, { genre = it })
                        if (hasInput) OutlinedTextField(input, changeInput,
                            readOnly = remote && !editingOnTv,
                            modifier = Modifier.fillMaxWidth().tvFocusHighlight(MaterialTheme.shapes.large, verticalInset = 8.dp)
                                .onFocusChanged { if (!it.isFocused) editingOnTv = false }
                                .remoteTextField(startEditing = { editingOnTv = true }),
                            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = !remote),
                            label = { Text(when (mode) {
                                StudioMode.Person -> appStringResource(R.string.ui_extra_full_name)
                                StudioMode.Similar -> appStringResource(R.string.ui_extra_movie_series_title)
                                else -> appStringResource(R.string.ui_label_733f3c033904)
                            }) }, placeholder = { Text(when (mode) {
                                StudioMode.Person -> "Christopher Nolan"
                                StudioMode.Similar -> "Interstellar"
                                else -> "Mind-bending sci-fi like Interstellar"
                            }) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    try {
                                        voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
                                    } catch (_: ActivityNotFoundException) {
                                        message = "Voice input is unavailable on this device."
                                    }
                                }, modifier = Modifier.tvIconFocus()) {
                                    Icon(painterResource(R.drawable.ic_action_mic), appStringResource(R.string.app_text_voice_search))
                                }
                            },
                            minLines = if (mode == StudioMode.Prompt) 2 else 1,
                            maxLines = if (mode == StudioMode.Prompt) 4 else 1, shape = MaterialTheme.shapes.large,
                            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
                        StudioChoices(format, count, { format = it }, { count = it })
                        Button(enabled = hasTmdbCatalog(tmdbKey) && (!hasInput || input.isNotBlank()) && !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).tvFocusHighlight(CircleShape), onClick = {
                                val request = StudioRequest(input.trim(), format, count, mode, genre.takeIf { mode == StudioMode.Genre })
                                work {
                                    studio.generate(request, library, tmdbKey)
                                    selectedId = null
                                    editingRequest = false
                                    list.scrollToItem(0)
                                }
                            }) { Icon(painterResource(R.drawable.ic_ai_studio), null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); ActionLabel(appTranslatedText("Find titles"), style = MaterialTheme.typography.titleMedium) }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        notice?.let { Text(appTranslatedText(it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                        message?.let { Text(if (it == "Voice input is unavailable on this device.") appStringResource(R.string.ui_extra_voice_unavailable) else appTranslatedText(it), color = MaterialTheme.colorScheme.error) }
                        }
                        }
                    }
                }
            }
            if (shelves.isNotEmpty() || options.daily) item(key = "shelves", contentType = "shelves") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(appTranslatedText("Your rows"), style = MaterialTheme.typography.titleMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 3.dp)) {
                        if (draft != null) item(key = "draft", contentType = "row-filter") {
                            FilterChip(selectedId == null, onClick = { selectedId = null }, label = { ActionLabel(appTranslatedText("Latest results")) },
                                modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 6.dp))
                        }
                        items(shelves, key = StudioShelf::id, contentType = { "row-filter" }) { shelf ->
                            FilterChip(selectedId == shelf.id, onClick = { selectedId = shelf.id },
                                label = { ActionLabel(shelf.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.widthIn(max = 188.dp).tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 6.dp))
                        }
                        if (options.daily) item(key = "refresh-daily", contentType = "row-action") {
                            OutlinedButton(onClick = {
                                work {
                                    studio.refreshDaily(library, tmdbKey, force = true)
                                    selectedId = DailyStudioShelf
                                }
                            }, enabled = hasTmdbCatalog(tmdbKey) && !busy,
                                modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("Refresh daily picks")) }
                        }
                    }
                }
            }
            if (selected != null) {
                val existing = shelves.firstOrNull { it.id == selected.id }
                item(key = "results-header", contentType = "results-header") {
                    if (selected.picks.size < selected.request.count) {
                        Text(appTranslatedFormat("Found %1\$s of %2\$s requested titles", selected.picks.size, selected.request.count),
                            Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StudioShelfHeader(selected, existing, busy, canRefresh = hasTmdbCatalog(tmdbKey),
                        pin = {
                            store.save(selected.copy(pinned = existing?.pinned != true))
                            selectedId = selected.id
                        },
                        refresh = {
                            work {
                                val result = studio.generate(selected.request, library, tmdbKey, force = true)
                                val refreshed = result.copy(id = selected.id, name = selected.name, pinned = selected.pinned)
                                store.save(refreshed)
                                store.keepDraft(refreshed)
                                selectedId = selected.id
                            }
                        },
                        delete = { delete = selected },
                        addAll = {
                            selected.picks.filterNot { it.title.key in savedKeys }
                                .forEach { saveToWatchlist(it.title.toMediaItem(), true) }
                        })
                }
                items(selected.picks, key = { "${selected.id}:${it.title.key}" }, contentType = { "recommendation" }) { pick ->
                    val saved = pick.title.key in savedKeys
                    StudioResult(pick, artwork, saved, open = { openTitle(pick.title) },
                        save = { saveToWatchlist(pick.title.toMediaItem(), !saved) })
                }
            }
        }
    }
    delete?.let { shelf ->
        AlertDialog(onDismissRequest = { delete = null }, title = { Text(appTranslatedText("Delete Home row?")) }, text = { Text(shelf.name) },
            confirmButton = { DialogActionButton(onClick = {
                store.delete(shelf.id)
                selectedId = null
                delete = null
            }) { ActionLabel(appTranslatedText("Delete")) } },
            dismissButton = { DialogActionButton(onClick = { delete = null }) { ActionLabel(appTranslatedText("Cancel")) } })
    }
}

@Composable
private fun StudioChoices(format: StudioFormat, count: Int, select: (StudioFormat) -> Unit, setCount: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 3.dp)) {
        items(StudioFormat.entries, key = { it.name }, contentType = { "format" }) { option ->
            FilterChip(format == option, { select(option) }, label = { ActionLabel(appTranslatedText(option.label)) },
                modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 6.dp))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(appTranslatedText("Number of titles"), style = MaterialTheme.typography.labelLarge)
        Text(appTranslatedFormat("%1\$s titles", count), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
    val range = 4f..16f
    val updateCount: (Float) -> Unit = { setCount(kotlin.math.round(it).toInt().coerceIn(4, 16)) }
    Slider(value = count.toFloat(), onValueChange = updateCount, valueRange = range, steps = 11,
        modifier = Modifier.fillMaxWidth().tvFocusHighlight(MaterialTheme.shapes.large)
            .remoteSliderKeys(usesTelevisionLayout(), count.toFloat(), range, 1f, updateCount))
}

@Composable
private fun StudioShelfHeader(
    shelf: StudioShelf, existing: StudioShelf?, busy: Boolean, canRefresh: Boolean,
    pin: () -> Unit, refresh: () -> Unit, delete: () -> Unit, addAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(shelf.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (shelf.picks.any { it.match != null }) appTranslatedText("AI-estimated match to your request") else appTranslatedText("Recommendations from the catalog"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 3.dp)) {
            item(key = "pin", contentType = "action") {
                OutlinedButton(onClick = pin, modifier = Modifier.tvFocusHighlight()) {
                    ActionLabel(if (existing?.pinned == true) appTranslatedText("Hide from Home") else appTranslatedText("Add to Home"))
                }
            }
            item(key = "watchlist", contentType = "action") {
                OutlinedButton(onClick = addAll, modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("Save all to Watchlist")) }
            }
            if (existing != null && shelf.id !in setOf(DailyStudioShelf, ForYouStudioShelf)) {
                item(key = "refresh", contentType = "action") {
                    OutlinedButton(onClick = refresh, enabled = !busy && canRefresh, modifier = Modifier.tvFocusHighlight()) {
                        ActionLabel(appTranslatedText("Refresh row"))
                    }
                }
                item(key = "delete", contentType = "action") {
                    TextButton(onClick = delete, modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("Delete row")) }
                }
            }
        }
    }
}

@Composable
private fun StudioResult(pick: StudioPick, artwork: TmdbService, saved: Boolean, open: () -> Unit, save: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).tvFocusHighlight(shape).clickable(onClick = open).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TmdbArtwork(pick.title.poster, false, artwork, Modifier.width(78.dp).aspectRatio(2f / 3f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(pick.title.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val kind = if (pick.title.kind == "tv") "TV series" else "Movie"
                    val details = listOfNotNull(pick.title.year.takeIf(String::isNotBlank), kind,
                        pick.match?.let { "$it% match" })
                    Text(details.joinToString(" / "), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    if (pick.reason.isNotBlank()) Text(pick.reason, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = save, modifier = Modifier.tvIconFocus()) {
                Icon(painterResource(if (saved) R.drawable.ic_action_watchlist_filled else R.drawable.ic_action_watchlist),
                    if (saved) "Remove from Watchlist" else "Save to Watchlist")
            }
        }
    }
}

@Composable
internal fun AiStudioHomeRow(shelf: StudioShelf, artwork: TmdbService, openStudio: () -> Unit, open: (TmdbTitle) -> Unit) {
    if (shelf.picks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_ai_studio), null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            Text(shelf.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = openStudio, modifier = Modifier.tvFocusHighlight()) { ActionLabel(appStringResource(R.string.nuvora_ai_studio)) }
        }
        MediaHorizontalList(shelf.picks, { it.title.key }) { pick ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PosterCard(pick.title, artwork, false, catalogCard = true) { open(pick.title) }
                pick.match?.let { Text(appTranslatedFormat("%1\$s%% match", it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
