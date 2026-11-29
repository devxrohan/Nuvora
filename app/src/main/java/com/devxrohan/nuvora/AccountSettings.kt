package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun accountSettingsContent(accounts: TrackingAccounts): LazyListScope.() -> Unit {
    val connected by accounts.sessions.collectAsState()
    val scope = rememberCoroutineScope()
    val animeContent = animeTrackingSettings(accounts.anime)
    val debridContent = debridAccountContent(accounts.debrid)
    val signIn = remember(accounts) { TrackerSignInRunner(accounts) }
    var editing by remember { mutableStateOf<Tracker?>(null) }
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf<Pair<Tracker, DeviceCode>?>(null) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun start(service: Tracker, credentials: TrackerCredentials) {
        busy = true
        error = null
        currentJob = scope.launch {
            try {
                signIn.signIn(service, credentials) { waiting = service to it }
                waiting = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                waiting = null
                error = failure.message ?: "Couldn't sign in"
            } finally {
                busy = false
            }
        }
    }

    val content: LazyListScope.() -> Unit = {
        item { Text(appStringResource(R.string.app_text_tracking_services), style = MaterialTheme.typography.titleLarge) }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        Tracker.entries.forEach { service ->
            item {
                ListItem(
                    headlineContent = { Text(service.label) },
                    supportingContent = { Text(if (service in connected) "Connected" else "Connect your account") },
                    trailingContent = {
                        TextButton(enabled = !busy, onClick = {
                            if (service in connected) {
                                scope.launch {
                                    try { accounts.disconnect(service) }
                                    catch (cancelled: CancellationException) { throw cancelled }
                                    catch (failure: Exception) { error = failure.message ?: "Couldn't disconnect" }
                                }
                            } else {
                                val saved = accounts.credentials(service)
                                id = saved.clientId
                                secret = saved.secret
                                editing = service
                            }
                        }) { Text(if (service in connected) "Disconnect" else "Connect") }
                    },
                )
            }
        }
        animeContent(this)
        debridContent(this)
    }

    editing?.let { service ->
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(appStringResource(R.string.ui_connect_account, service.label)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(id, { id = it }, modifier = Modifier.remoteTextField(),
                    label = { Text(appStringResource(R.string.app_text_client_id)) }, singleLine = true)
                if (service == Tracker.Trakt) OutlinedTextField(secret, { secret = it }, label = { Text(appStringResource(R.string.app_text_client_secret)) },
                    modifier = Modifier.remoteTextField(), singleLine = true, visualTransformation = PasswordVisualTransformation())
            }
        }, confirmButton = {
            TextButton(enabled = id.isNotBlank() && (service != Tracker.Trakt || secret.isNotBlank()), onClick = {
                val credentials = TrackerCredentials(id, secret)
                editing = null
                start(service, credentials)
            }) { Text(appStringResource(R.string.setup_next)) }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text(appStringResource(R.string.nuvora_cancel)) } })
    }

    waiting?.let { (service, code) ->
        fun cancel() {
            currentJob?.cancel()
            waiting = null
        }
        TrackingAuthorizationDialog(service, code, ::cancel)
    }
    return content

}
