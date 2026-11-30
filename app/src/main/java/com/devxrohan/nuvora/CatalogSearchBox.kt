package com.devxrohan.nuvora

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun catalogTitleSuggestions(
    artwork: TmdbService,
    apiKey: String,
    term: String,
    active: Boolean,
): List<String> = key(artwork, apiKey, term, active) {
    val suggestions by produceState(emptyList<String>()) {
        if (!active || term.length < 2) return@produceState
        val cached = artwork.cachedTitleSuggestions(term, apiKey)
        if (cached != null) {
            value = cached
            return@produceState
        }
        delay(160)
        value = artwork.titleSuggestions(term, apiKey).ifEmpty {
            withContext(Dispatchers.Default) { artwork.browsedTitleSuggestions(term) }
        }
    }
    suggestions
}

@Composable
internal fun CatalogSearchBox(
    query: String, label: String, requester: FocusRequester, autoFocus: Boolean,
    change: (String) -> Unit, submit: (String) -> Unit, options: (() -> Unit)?,
    filtered: Boolean, recents: List<String>, suggestions: List<String>, clearHistory: () -> Unit,
    focusBelow: () -> Boolean = { false },
    focusChanged: (Boolean) -> Unit = {},
    focusRequest: Int = 0,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val remote = usesTelevisionLayout()
    var editingOnTv by remember { mutableStateOf(false) }
    LaunchedEffect(editingOnTv) {
        if (remote && editingOnTv) {
            withFrameNanos { }
            keyboard?.show()
        }
    }
    val context = LocalContext.current
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        if (reply.resultCode == Activity.RESULT_OK) {
            reply.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)?.let {
                    change(it)
                    requester.requestFocus()
                }
        }
    }
    LaunchedEffect(autoFocus, remote, focusRequest) {
        if (autoFocus) {
            withFrameNanos { }
            requester.requestFocus()
            if (!remote) keyboard?.show()
        }
    }

    val suggestionFocus = remember { FocusRequester() }
    fun submitTerm(value: String) {
        if (value.trim().length >= 2) {
            editingOnTv = false
            keyboard?.hide()
            submit(value)
        }
    }

    Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            val buttons: @Composable () -> Unit = {
                Row {
                    IconButton(onClick = {
                        keyboard?.hide()
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        try { speech.launch(intent) }
                        catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, "Voice input is unavailable on this device", Toast.LENGTH_SHORT).show()
                        }
                    }, modifier = Modifier.tvIconFocus()) {
                        Icon(painterResource(R.drawable.ic_action_mic), appStringResource(R.string.app_text_voice_search))
                    }
                    if (options != null) IconButton(onClick = { keyboard?.hide(); options() }, modifier = Modifier.tvIconFocus()) {
                        Icon(painterResource(R.drawable.ic_action_filter), appStringResource(R.string.app_text_search_filters),
                            tint = if (filtered) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                }
            }
            val field: @Composable (Modifier) -> Unit = { modifier ->
                TextField(value = query, onValueChange = change, singleLine = true,
                    readOnly = remote && !editingOnTv,
                    modifier = modifier.fillMaxWidth().focusRequester(requester)
                        .tvFocusHighlight(RoundedCornerShape(20.dp), verticalInset = 3.dp, horizontalInset = 3.dp)
                        .onFocusChanged {
                            if (!it.isFocused) editingOnTv = false
                            focusChanged(it.isFocused)
                        }.onPreviewKeyEvent { event ->
                            if (!remote || (event.key != Key.Enter && event.key != Key.NumPadEnter)) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyUp) {
                                if (editingOnTv) submitTerm(query) else editingOnTv = true
                            }
                            true
                        }.remoteTextField(focusBelow = {
                            if (recents.isNotEmpty() || suggestions.isNotEmpty()) {
                                runCatching { suggestionFocus.requestFocus() }.getOrDefault(false)
                            } else focusBelow()
                        }, startEditing = { editingOnTv = true }),
                    placeholder = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { DestinationIcon(Destination.Search) },
                    trailingIcon = if (remote) null else buttons,
                    colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = !remote),
                    keyboardActions = KeyboardActions(
                        onSearch = { submitTerm(query) },
                        onDone = { submitTerm(query) },
                        onGo = { submitTerm(query) },
                    ))
            }
            if (remote) {
                Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    field(Modifier.weight(1f))
                    buttons()
                }
            } else field(Modifier)

            if (recents.isNotEmpty() || suggestions.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                LazyColumn(Modifier.heightIn(max = 230.dp)) {
                    val entries = suggestions.map { it to false } + recents.map { it to true }
                    items(entries, key = { (title, recent) -> "$recent:$title" }) { (title, recent) ->
                        val focus = if (title == entries.first().first)
                            Modifier.focusRequester(suggestionFocus) else Modifier
                        TextButton(onClick = { submitTerm(title) }, modifier = Modifier.fillMaxWidth().then(focus).tvFocusHighlight()) {
                            Icon(painterResource(if (recent) R.drawable.ic_action_history else R.drawable.ic_nav_search), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (recents.isNotEmpty()) TextButton(onClick = clearHistory,
                    modifier = Modifier.align(Alignment.End).padding(end = 6.dp).tvFocusHighlight()) {
                    Text(appStringResource(R.string.app_text_clear_recent_searches))
                }
            }
        }
    }
}

internal data class SearchProviderOption(val key: String, val name: String, val iconUrl: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchFilterSheet(
    filter: CatalogSearchFilter, setFilter: (CatalogSearchFilter) -> Unit,
    close: () -> Unit, providers: List<SearchProviderOption> = emptyList(), chosen: Set<String>? = null,
    setProviders: ((Set<String>?) -> Unit)? = null,
    filters: List<CatalogSearchFilter> = CatalogSearchFilter.entries,
    artwork: TmdbService? = null, scopedProvider: SearchProviderOption? = null,
) {
    val remote = usesTelevisionLayout()
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEach { option ->
                    CatalogChoiceChip(filter == option, { setFilter(option) }, label = { Text(option.displayLabel()) })
                }
            }
            if (scopedProvider != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Checkbox(true, onCheckedChange = null)
                if (artwork != null) ProviderBadge(scopedProvider.name, scopedProvider.iconUrl, artwork)
                Text(scopedProvider.name, style = MaterialTheme.typography.bodyMedium)
            }
            if (setProviders != null && providers.isNotEmpty()) {
                val all = providers.map(SearchProviderOption::key).toSet()
                val enabled = chosen ?: all
                Row(Modifier.fillMaxWidth().tvFocusHighlight(MaterialTheme.shapes.small).toggleable(enabled == all, role = Role.Checkbox) { setProviders(if (it) null else emptySet()) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(enabled == all, onCheckedChange = null)
                    Text(appStringResource(R.string.app_text_all_providers), Modifier.padding(start = 12.dp))
                }
                LazyColumn(Modifier.heightIn(max = if (remote) 175.dp else 300.dp)) {
                    items(providers, key = SearchProviderOption::key, contentType = { "provider" }) { provider ->
                        val selected = provider.key in enabled
                        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).tvFocusHighlight(MaterialTheme.shapes.small)
                            .toggleable(selected, role = Role.Checkbox) { checked ->
                                setProviders((if (checked) enabled + provider.key else enabled - provider.key).takeUnless { it == all })
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(selected, onCheckedChange = null)
                            if (artwork != null) ProviderBadge(provider.name, provider.iconUrl, artwork)
                            Text(provider.name, Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    if (remote) AlertDialog(onDismissRequest = close, title = { Text(appStringResource(R.string.app_text_search_filters)) }, text = content,
        confirmButton = { TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = close) { Text(appStringResource(R.string.ui_setup_done)) } })
    else ModalBottomSheet(onDismissRequest = close) {
        Text(appStringResource(R.string.app_text_search_filters), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        content()
        TextButton(onClick = close, modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp)) { Text(appStringResource(R.string.ui_setup_done)) }
    }
}
