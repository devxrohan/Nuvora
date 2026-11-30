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
                if (found != null) play(found) else failure = true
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
    PlaybackFindingScreen(request.item, artwork) {
        if (failure) {
            Text(appStringResource(R.string.app_text_no_playable_link_found), color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_previous), color = Color.White) }
                Button(onClick = { failure = false; attempt++ }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_retry)) }
            }
        } else {
            PlaybackFindingProgress()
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
            if (mark == null) Text(playbackDisplayTitle(item), color = Color.White,
                style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            else Image(mark.asImageBitmap(), item.title, Modifier.heightIn(max = 126.dp), contentScale = ContentScale.Fit)
            content()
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
