package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import dev.devxrohan.cs3engine.host.BrokerClock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal class PendingPlayback(
    val item: MediaItem,
    val resolve: suspend () -> PlaybackLaunch?,
    val returnToDetail: ((PlaybackLaunch) -> Unit)?,
)

@Composable
internal fun ResolvingPlayback(request: PendingPlayback, artwork: TmdbService, close: () -> Unit, play: (PlaybackLaunch) -> Unit) {
    var failure by remember(request) { mutableStateOf(false) }
    var attempt by remember(request) { mutableIntStateOf(0) }
    var skipped by remember(request) { mutableStateOf(false) }
    var waitingOption by remember(request) { mutableStateOf<String?>(null) }
    val owner = LocalContext.current.findActivity() as? androidx.lifecycle.LifecycleOwner
    LaunchedEffect(request, attempt, owner) {
        suspend fun resolve() {
            try {
                val found = coroutineScope {
                    val work = async { request.resolve() }
                    try {
                        if (BrokerClock.shared.await(work, 40_000)) work.await() else null
                    } finally {
                        work.cancel()
                    }
                }
                if (found != null) play(found.copy(skipFindingScreen = skipped)) else failure = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            }
        }
        if (owner == null) resolve()
        else owner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (!failure) resolve()
            awaitCancellation()
        }
    }
    BackHandler(onBack = close)
    if (skipped && !failure) {
        PlaybackWaitingScreen(request.item.title, close, openOptions = { waitingOption = it })
        waitingOption?.let { option ->
            AlertDialog(
                onDismissRequest = { waitingOption = null },
                title = { Text(option) },
                text = { Text(if (option == "Source") "Looking for sources…" else "Tracks will show when a source opens.") },
                confirmButton = {
                    TextButton(onClick = { waitingOption = null }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.nuvora_close)) }
                },
            )
        }
        return
    }
    PlaybackFindingScreen(request.item, artwork) {
        if (failure) {
            Text(appStringResource(R.string.app_text_no_playable_link_found), color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_previous), color = Color.White) }
                Button(onClick = { failure = false; attempt++ }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_retry)) }
            }
        } else {
            PlaybackFindingProgress()
            SkipFindingButton { skipped = true }
        }
    }
}

@Composable
internal fun PlaybackFindingScreen(item: MediaItem, artwork: TmdbService,
    content: @Composable ColumnScope.() -> Unit = { PlaybackFindingProgress() },
) {
    val logo by produceState<android.graphics.Bitmap?>(null, item.logoUrl) {
        value = item.logoUrl?.let { artwork.artwork(it, wide = true) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            val mark = logo
            if (mark == null) Text(item.title, color = Color.White,
                style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            else Image(mark.asImageBitmap(), item.title, Modifier.heightIn(max = 126.dp), contentScale = ContentScale.Fit)
            content()
        }
    }
}

@Composable
private fun PlaybackWaitingScreen(title: String, close: () -> Unit, openOptions: (String) -> Unit) {
    val backFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    LaunchedEffect(remote) { if (remote) backFocus.requestFocus() }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerIcon(R.drawable.ic_action_back, appStringResource(R.string.setup_previous), Modifier.focusRequester(backFocus), close)
            Text(title, Modifier.padding(start = 8.dp), color = Color.White,
                style = MaterialTheme.typography.titleMedium, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        CircularProgressIndicator(Modifier.align(Alignment.Center).size(30.dp), color = Color.White, strokeWidth = 2.dp)
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = { openOptions("Source") }, modifier = Modifier.tvFocusHighlight()) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_player_sources), null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text(appStringResource(R.string.ui_video_source), color = Color.White)
            }
            TextButton(onClick = { openOptions("Tracks") }, modifier = Modifier.tvFocusHighlight()) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_player_tracks), null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text(appStringResource(R.string.ui_tracks), color = Color.White)
            }
        }
    }
}

@Composable
internal fun SkipFindingButton(skip: () -> Unit) {
    val skipFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    LaunchedEffect(remote) { if (remote) skipFocus.requestFocus() }
    OutlinedButton(onClick = skip, modifier = Modifier.focusRequester(skipFocus).tvFocusHighlight()) {
        Text(appStringResource(R.string.app_text_skip), color = Color.White)
    }
}

@Composable
internal fun PlaybackFindingProgress() {
    CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.dp)
    Text(appStringResource(R.string.app_text_finding_links), color = Color.White.copy(alpha = .82f))
}
