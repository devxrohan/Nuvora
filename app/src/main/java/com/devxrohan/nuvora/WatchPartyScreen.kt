package com.devxrohan.nuvora

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun WatchPartyLobby(room: WatchPartyRoom, artwork: TmdbService, watch: (PartyMediaSelection) -> Unit, openAccount: () -> Unit) {
    val roomId = room.id
    val lifecycle = (LocalContext.current.findActivity() as? LifecycleOwner)?.lifecycle
    LaunchedEffect(roomId, lifecycle) {
        if (roomId == null || lifecycle == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (room.id == roomId) {
                delay(4_000)
                tmdbLookup { room.heartbeat() }
            }
        }
    }
    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.TopCenter) {
        val floating = LocalFloatingNavEndSpace.current > 0.dp
        val panel = when {
            roomId == null -> Modifier.heightIn(max = if (floating) 280.dp else 320.dp)
            floating -> Modifier.heightIn(max = 520.dp).fillMaxHeight()
            else -> Modifier.fillMaxHeight()
        }
        Surface(Modifier.widthIn(max = if (roomId == null) 420.dp else 660.dp).fillMaxWidth()
            .padding(bottom = LocalFloatingNavEndSpace.current).then(panel).padding(vertical = 6.dp),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
            PartyRoomContent(room, artwork, watch = watch, openAccount = openAccount)
        }
    }
}

@Composable
internal fun WatchPartyPanel(
    room: WatchPartyRoom, artwork: TmdbService, item: MediaItem, episode: MediaEpisode?,
    visible: Boolean, player: AdaptivePlaybackEngine, sideBySide: Boolean, identify: suspend (MediaItem) -> MediaItem,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val remote = usesTelevisionLayout()
    androidx.activity.compose.BackHandler(visible, onBack = close)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        if (visible) Box(Modifier.matchParentSize()
            .background(Color.Black.copy(alpha = if (sideBySide) 0f else .28f))
            .focusProperties { canFocus = false }.clickable(onClick = close))
        val width = playerDrawerWidth(maxWidth, remote)
        val direction = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Ltr) 1 else -1
        AnimatedVisibility(visible, Modifier.width(width).fillMaxHeight().imePadding(),
            enter = slideInHorizontally(tween(230)) { it * direction } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(210)) { it * direction } + fadeOut(tween(180))) {
            val drawerFocus = if (remote && visible) Modifier
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup() else Modifier
            Surface(Modifier.fillMaxSize().then(drawerFocus), color = MaterialTheme.colorScheme.surfaceContainer,
                shape = PlayerDrawerShape) {
                PartyRoomContent(room, artwork, create = { room.create(identify(item), episode, player) },
                    playerPanel = true, workScope = scope)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyRoomContent(
    room: WatchPartyRoom, artwork: TmdbService, modifier: Modifier = Modifier,
    create: (suspend () -> Unit)? = null, watch: ((PartyMediaSelection) -> Unit)? = null,
    playerPanel: Boolean = false, openAccount: (() -> Unit)? = null, workScope: CoroutineScope? = null,
) {
    val localScope = rememberCoroutineScope()
    val scope = workScope ?: localScope
    val codeFocus = remember { FocusRequester() }
    val startFocus = remember { FocusRequester() }
    val tabsFocus = remember { FocusRequester() }
    val signInFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val remote = usesTelevisionLayout()
    val revision by NuvioCloudAccount.sessionChanges.collectAsState()
    val connected = remember(room, revision) { room.signedIn() }
    val roomId = room.id.takeIf { connected }
    val media = room.selection()
    val codeOfRoom = room.info?.text("code")
    var code by remember(room.inviteCode) { mutableStateOf(room.inviteCode.orEmpty()) }
    var lobbyBusy by remember { mutableStateOf(false) }
    var lobbyStatus by remember { mutableStateOf<String?>(null) }
    var chat by remember(roomId) { mutableStateOf(false) }
    var ending by remember(roomId) { mutableStateOf(false) }
    var removing by remember(roomId) { mutableStateOf<WatchPartyMember?>(null) }
    val localProfile by produceState<NuvioAccountProfile?>(null, connected, revision, roomId) {
        if (connected && roomId == null) value = room.localProfile()
    }
    val busy = if (playerPanel) room.panelBusy else lobbyBusy
    val status = if (playerPanel) room.panelStatus else lobbyStatus

    fun work(block: suspend () -> Unit) {
        if (busy) return
        keyboard?.hide()
        if (playerPanel) {
            room.panelBusy = true
            room.panelStatus = null
        } else {
            lobbyBusy = true
            lobbyStatus = null
        }
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = failure.message ?: "Watch Party is unavailable."
                if (playerPanel) room.panelStatus = message else lobbyStatus = message
            } finally {
                if (playerPanel) room.panelBusy = false else lobbyBusy = false
            }
        }
    }

    LaunchedEffect(remote, connected, roomId) {
        if (!remote) return@LaunchedEffect
        val target = when {
            roomId != null -> tabsFocus
            !connected && openAccount != null -> signInFocus
            !connected -> return@LaunchedEffect
            create != null -> startFocus
            else -> codeFocus
        }
        withFrameNanos { }
        runCatching { target.requestFocus() }
    }

    val fullHeight = playerPanel || roomId != null
    val compactLobby = !fullHeight && LocalFloatingNavEndSpace.current > 0.dp
    val sizing = if (fullHeight) Modifier.fillMaxHeight() else Modifier
    Column(modifier.fillMaxWidth().then(sizing).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (playerPanel) Text(appTranslatedText("Watch Party"), style = MaterialTheme.typography.titleLarge)
        if (roomId == null) {
            Column(Modifier.weight(1f, fill = fullHeight).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compactLobby) 8.dp else 12.dp)) {
                if (!playerPanel) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_watch_party), null, Modifier.padding(if (compactLobby) 10.dp else 16.dp).size(if (compactLobby) 22.dp else 28.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                if (playerPanel && localProfile != null) {
                    PartyAvatar(localProfile?.name.orEmpty(), localProfile?.avatarUrl, localProfile?.avatarColor, artwork)
                }
                Text(appTranslatedText(if (playerPanel) "Watch together" else "Join a watch party"),
                    style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                if (!connected) {
                    Text(appTranslatedText("Sign in to your Nuvio account to join or create a room."),
                        style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    if (openAccount != null) Button(onClick = openAccount, modifier = Modifier.focusRequester(signInFocus).tvFocusHighlight()) {
                        ActionLabel(appTranslatedText("Sign in"))
                    }
                } else {
                    if (create != null) {
                        Button(onClick = { work(create) }, enabled = !busy,
                            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().focusRequester(startFocus).tvFocusHighlight()) {
                            ActionLabel(appTranslatedText("Start watch party"))
                        }
                        HorizontalDivider()
                    }
                    Text(appTranslatedText("Enter the room code from your host."), textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val joinEnabled = !busy && PartyCodeFormat.matches(code.trim())
                    AppTextField(code, { raw ->
                        code = partyInviteCode(raw) ?: raw.filter { it.isLetterOrDigit() || it == '-' }.take(20)
                    }, modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().focusRequester(codeFocus),
                        enabled = !busy, singleLine = true, shape = RoundedCornerShape(16.dp),
                        textStyle = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, textAlign = TextAlign.Center),
                        placeholder = { Text(appTranslatedText("Room code"), Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Go,
                            showKeyboardOnFocus = !remote),
                        keyboardActions = KeyboardActions(onGo = { if (joinEnabled) work { room.join(code) } }))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                        Button(onClick = { work { room.join(code) } }, enabled = joinEnabled,
                            modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("Join")) }
                    }
                    if (!playerPanel) Text(appTranslatedText("To host, start a party from the player."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center)
                }
            }
        } else {
            PartySections(chat, pickChat = { chat = it }, tabsFocus, Modifier.align(Alignment.CenterHorizontally))
            if (chat) PartyChatContent(room, roomId, artwork, Modifier.weight(1f).fillMaxWidth())
            else {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    codeOfRoom?.let { PartyCode(it, Modifier.fillMaxWidth()) }
                    val members = room.members()
                    val capacity = room.info?.number("max_members")?.coerceAtLeast(members.size)
                    Text(if (capacity == null) appTranslatedFormat("%1\$s in the room", members.size)
                        else appTranslatedFormat("%1\$s of %2\$s seats filled", members.size, capacity),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    members.forEach { member ->
                        PartyMemberRow(member, room, artwork,
                            remove = if (room.isHost && member.id != room.memberId) ({ removing = member }) else null)
                    }
                    if (room.isHost) SettingsSwitchRow("Only the host can control playback", room.hostOnly,
                        { enabled -> work { room.setHostOnly(enabled) } },
                        "Keep shared play, pause and seek controls with the host.", enabled = !busy)
                    if (media != null) PartyNowPlaying(media, artwork, playerPanel)
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                    if (watch != null && media != null) Button(onClick = { watch(media) },
                        modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("Watch now")) }
                    if (room.isHost) TextButton(onClick = { ending = true }, enabled = !busy,
                        modifier = Modifier.tvFocusHighlight()) { ActionLabel(appTranslatedText("End party")) }
                    OutlinedButton(onClick = { work { room.leave() } }, enabled = !busy,
                        modifier = Modifier.tvFocusHighlight()) {
                        ActionLabel(appTranslatedText("Leave room"))
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(appTranslatedText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    if (ending) PartyConfirm("End party?", "Everyone will be disconnected.", "End party", { ending = false }) {
        ending = false
        work { room.end() }
    }
    removing?.let { member ->
        PartyConfirm("Remove from party?", member.name, "Remove", { removing = null }) {
            removing = null
            work { room.removeMember(member) }
        }
    }
}

@Composable
private fun PartyCode(code: String, modifier: Modifier) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(1800); copied = false }
    }
    val shape = RoundedCornerShape(18.dp)
    Surface(onClick = {
        clipboard?.setPrimaryClip(ClipData.newPlainText("Watch Party room code", code))
        copied = clipboard != null
    }, modifier = modifier.tvFocusHighlight(shape), shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(appTranslatedText(if (copied) "Code copied" else "Room code"),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(code, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(painterResource(if (copied) R.drawable.ic_action_check else R.drawable.ic_party_copy),
                if (copied) appTranslatedText("Code copied") else appStringResource(R.string.party_copy_room_code), Modifier.size(21.dp))
        }
    }
}

@Composable
private fun PartyNowPlaying(media: PartyMediaSelection, artwork: TmdbService, compact: Boolean) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val poster = media.item.bannerUrl ?: media.item.posterUrl
            if (!compact && poster.isNotBlank()) TmdbArtwork(poster, true, artwork,
                Modifier.fillMaxWidth().aspectRatio(16f / 8f), flat = true)
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(appTranslatedText("Now watching"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(media.item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val episode = episodeDisplayTag(media.season, media.episode)
                listOfNotNull(episode, media.episodeTitle).joinToString(" · ").takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PartySections(chat: Boolean, pickChat: (Boolean) -> Unit, roomFocus: FocusRequester, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Surface(modifier.widthIn(max = 420.dp).fillMaxWidth(), shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(false, true).forEach { option ->
                val selected = option == chat
                val cell = RoundedCornerShape(12.dp)
                val colors = MaterialTheme.colorScheme
                Box(Modifier.weight(1f).then(if (option) Modifier else Modifier.focusRequester(roomFocus))
                    .heightIn(min = 44.dp).clip(cell)
                    .background(if (selected) colors.secondaryContainer else Color.Transparent)
                    .tvFocusHighlight(cell).selectable(selected, role = Role.Tab) { pickChat(option) },
                    contentAlignment = Alignment.Center) {
                    ActionLabel(appStringResource(if (option) R.string.party_tab_chat else R.string.party_tab_room),
                        color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun PartyAvatar(name: String, avatarUrl: String?, hex: String?, artwork: TmdbService, modifier: Modifier = Modifier.size(42.dp)) {
    val colors = MaterialTheme.colorScheme
    val color = hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
    TmdbArtwork(avatarUrl, false, artwork, modifier.clip(CircleShape), profile = true, flat = true, fallback = {
        Box(Modifier.fillMaxSize().background(color ?: colors.primaryContainer), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase().ifBlank { "?" }, color = if (color == null) colors.onPrimaryContainer else Color.White,
                style = MaterialTheme.typography.titleMedium)
        }
    })
}

@Composable
private fun PartyMemberRow(member: WatchPartyMember, room: WatchPartyRoom, artwork: TmdbService, remove: (() -> Unit)?) {
    val state = when (member.status) {
        "watching", "playing", "ready" -> "Watching"
        "paused" -> "Paused"
        "buffering", "waiting", "loading" -> "Buffering"
        "browsing" -> "Browsing"
        else -> "Connected"
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PartyAvatar(member.name, member.avatarUrl, member.avatarColor, artwork)
        Column(Modifier.weight(1f)) {
            val name = if (member.id == room.memberId) appTranslatedFormat("%1\$s (You)", member.name) else member.name
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(appTranslatedText(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (member.id == room.hostId) Text(appTranslatedText("Host"), color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium)
        if (remove != null) TextButton(onClick = remove, modifier = Modifier.tvFocusHighlight()) {
            ActionLabel(appStringResource(R.string.ui_action_remove))
        }
    }
}

@Composable
private fun PartyConfirm(title: String, detail: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(appTranslatedText(title)) },
        text = { Text(appTranslatedText(detail)) },
        confirmButton = { DialogActionButton(onClick = confirm) { ActionLabel(appTranslatedText(action)) } },
        dismissButton = { DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } })
}
