package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun PartyChatContent(room: WatchPartyRoom, roomId: String, artwork: TmdbService, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var messages by remember(roomId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var draft by remember(roomId) { mutableStateOf("") }
    var pendingId by remember(roomId) { mutableStateOf<String?>(null) }
    var sending by remember(roomId) { mutableStateOf(false) }
    var error by remember(roomId) { mutableStateOf<String?>(null) }
    fun merge(incoming: List<JSONObject>) {
        if (incoming.isEmpty()) return
        messages = (messages + incoming).filter { it.optLong("id") > 0 }
            .distinctBy { it.optLong("id") }.sortedBy { it.optLong("id") }.takeLast(100)
    }
    val lifecycle = (LocalContext.current.findActivity() as? LifecycleOwner)?.lifecycle
    LaunchedEffect(roomId, lifecycle) {
        if (lifecycle == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (room.id == roomId) {
                try {
                    merge(room.listChat(roomId, messages.lastOrNull()?.optLong("id")))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A failed refresh must not disrupt synchronized playback.
                }
                delay(3_000)
            }
        }
    }
    LaunchedEffect(messages.lastOrNull()?.optLong("id")) {
        if (messages.isNotEmpty()) list.scrollToItem(messages.lastIndex)
    }
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (messages.isEmpty()) {
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
                    Icon(painterResource(R.drawable.ic_party_chat), null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(appStringResource(R.string.party_empty_chat), style = MaterialTheme.typography.titleMedium)
                    Text(appTranslatedText("Only people in this party can see the chat."), textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            } else LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val members = room.members().associateBy(WatchPartyMember::id)
                items(messages, key = { it.optLong("id") }) { message ->
                    val senderId = message.text("member_id")
                    val mine = message.optBoolean("mine") || senderId != null && senderId == room.memberId
                    val member = members[senderId]
                    val name = member?.name ?: message.text("display_name") ?: message.text("name") ?: "Viewer"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, if (mine) Alignment.End else Alignment.Start),
                        verticalAlignment = Alignment.Bottom) {
                        if (!mine) PartyAvatar(name, member?.avatarUrl, member?.avatarColor, artwork, Modifier.size(28.dp))
                        Column(Modifier.widthIn(max = 330.dp).weight(1f, fill = false),
                            horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                            Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Surface(shape = MaterialTheme.shapes.medium,
                                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Text(message.text("body").orEmpty(), Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AccountInput(draft, { draft = it.take(400); pendingId = null; error = null }, "Message",
                    Modifier.weight(1f), enabled = !sending, alwaysShowHint = true)
                FilledTonalIconButton(onClick = {
                    val body = draft.trim()
                    val clientId = pendingId ?: UUID.randomUUID().toString().replace("-", "").take(20)
                    pendingId = clientId
                    sending = true
                    error = null
                    scope.launch {
                        try {
                            merge(listOf(room.sendChat(roomId, body, clientId)))
                            draft = ""
                            pendingId = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "Message could not be sent. Try again."
                        } finally {
                            sending = false
                        }
                    }
                }, enabled = !sending && draft.isNotBlank(), modifier = Modifier.tvIconFocus()) {
                    Icon(painterResource(R.drawable.ic_party_send), appTranslatedText(if (sending) "Sending" else "Send"))
                }
            }
            error?.let { Text(appTranslatedText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
