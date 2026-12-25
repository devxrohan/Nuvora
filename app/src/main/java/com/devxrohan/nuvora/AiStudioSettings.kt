package com.devxrohan.nuvora

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AiStudioSettings(store: AiStudioStore, studio: AiStudio, close: () -> Unit) {
    val settings by store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var key by remember(settings.provider) { mutableStateOf(store.credential(settings.provider).orEmpty()) }
    var keyVisible by remember { mutableStateOf(false) }
    var provider by rememberSaveable { mutableStateOf(settings.provider) }
    var removeKey by rememberSaveable { mutableStateOf(false) }
    var model by rememberSaveable { mutableStateOf(settings.model) }
    var endpoint by rememberSaveable { mutableStateOf(settings.endpoint) }
    var daily by rememberSaveable { mutableStateOf(settings.daily) }
    var personalize by rememberSaveable { mutableStateOf(settings.personalize) }
    var message by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val hasCredential = store.hasCredential(provider)
    val credentialLabel = when (provider) {
        StudioProvider.Puter -> "Puter auth token"
        StudioProvider.Custom -> "API key (optional)"
        else -> "${provider.label} API key"
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = navigationEndPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(appTranslatedText("Recommendation source"), style = MaterialTheme.typography.titleLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 3.dp)) {
                        items(StudioProvider.entries.filterNot { it == StudioProvider.Catalog }, key = StudioProvider::name, contentType = { "provider" }) { option ->
                            FilterChip(provider == option, onClick = {
                                saved = false
                                message = null
                                provider = option
                                key = store.credential(option).orEmpty()
                                keyVisible = false
                                model = store.modelFor(option)
                                endpoint = store.customEndpoint()
                                removeKey = false
                            }, enabled = !testing && !saving, label = { ActionLabel(appTranslatedText(option.label)) },
                                modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 6.dp))
                        }
                    }
                    Text(when (provider) {
                        StudioProvider.Catalog -> appTranslatedText("Choose an AI provider to connect your account.")
                        StudioProvider.Gemini -> appStringResource(R.string.ui_extra_ai_gemini)
                        StudioProvider.Puter -> appStringResource(R.string.ui_extra_ai_puter)
                        StudioProvider.Custom -> appTranslatedText("Use an HTTPS OpenAI-compatible chat endpoint.")
                        else -> appTranslatedText("Connect your account using an API key and a supported model.")
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (provider != StudioProvider.Catalog) {
                        Text(appTranslatedText(if (removeKey) "Credential will be removed" else if (store.credential(provider) != null) "API credential saved" else "No credential saved"),
                            color = if (hasCredential && !removeKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                        AccountInput(key, { key = it.take(4096); removeKey = false; saved = false }, credentialLabel,
                            modifier = Modifier.fillMaxWidth(), alwaysShowHint = true,
                            visualTransformation = if (keyVisible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = { CredentialVisibility(keyVisible) { keyVisible = !keyVisible } })
                        if (provider == StudioProvider.Custom) {
                            AccountInput(endpoint, { endpoint = it.take(500); saved = false }, "HTTPS API endpoint",
                                modifier = Modifier.fillMaxWidth(), alwaysShowHint = true)
                        }
                        Text(appTranslatedText("Model ID"), style = MaterialTheme.typography.labelLarge)
                        AccountInput(model, { model = it.take(160); saved = false }, "Model ID", modifier = Modifier.fillMaxWidth(), alwaysShowHint = true)
                        ActionFlow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (provider.portal.isNotBlank()) TextButton(onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.portal))) }
                                    .onFailure { message = "Open the provider dashboard in a browser." }
                            }, modifier = Modifier.tvFocusHighlight()) {
                                ActionLabel(appTranslatedText("Get API key"))
                            }
                            if (store.credential(provider) != null) TextButton(onClick = {
                                removeKey = !removeKey
                                key = if (removeKey) "" else store.credential(provider).orEmpty()
                                keyVisible = false
                            }, modifier = Modifier.tvFocusHighlight()) {
                                ActionLabel(if (removeKey) appTranslatedText("Keep credential") else appTranslatedText("Remove credential"))
                            }
                        }
                        OutlinedButton(onClick = {
                            testing = true
                            message = null
                            saved = false
                            val selectedProvider = provider
                            val selectedKey = key.trim().ifBlank { store.credential(selectedProvider).orEmpty() }
                            val selectedModel = model.trim().ifBlank { selectedProvider.defaultModel }
                            val selectedEndpoint = endpoint
                            scope.launch {
                                try {
                                    studio.testProvider(selectedProvider, selectedKey, selectedModel, selectedEndpoint)
                                    saved = true
                                    message = "Connection verified"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    message = failure.message ?: "Connection failed."
                                } finally {
                                    testing = false
                                }
                            }
                        }, enabled = !testing && !saving && !removeKey &&
                            (provider == StudioProvider.Custom || key.isNotBlank() || hasCredential) &&
                            (model.isNotBlank() || provider.defaultModel.isNotBlank()),
                            modifier = Modifier.fillMaxWidth().tvFocusHighlight()) {
                            ActionLabel(appTranslatedText(if (testing) "Testing connection..." else "Test connection"))
                        }
                    }
                }
            }
            SettingsGroup("Personalization") {
                SettingsSwitchRow("Daily Home row", daily, { daily = it }, "Refresh when you open Home on a new day")
                HorizontalDivider()
                SettingsSwitchRow("Use viewing taste", personalize, { personalize = it },
                    if (provider == StudioProvider.Catalog) "Use recent watches and saved titles for Daily Picks."
                    else "Allow the selected AI provider to receive up to 12 recent or saved title names and years.")
            }
            message?.let { Text(appTranslatedText(it), color = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
            Button(onClick = {
                saving = true
                saved = false
                message = null
                scope.launch {
                    try {
                        store.configure(provider, key, removeKey, model, daily, personalize, endpoint)
                        key = store.credential(provider).orEmpty()
                        keyVisible = false
                        removeKey = false
                        saved = true
                        message = "Settings saved"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        message = failure.message ?: "Couldn't save AI settings."
                    } finally {
                        saving = false
                    }
                }
            }, enabled = !saving && !testing, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFocusHighlight()) { ActionLabel(appTranslatedText(if (saving) "Saving..." else "Save settings")) }
            OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth().tvFocusHighlight()) { ActionLabel(appTranslatedText("Done")) }
        }
    }
}
