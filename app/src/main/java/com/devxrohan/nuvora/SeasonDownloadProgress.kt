package com.devxrohan.nuvora

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class SeasonDownloadStatus(val total: Int, val checked: Int = 0, val queued: Int = 0)

@Composable
internal fun SeasonDownloadProgress(status: SeasonDownloadStatus, close: () -> Unit) {
    val completed = status.checked >= status.total
    AlertDialog(onDismissRequest = close, title = { Text(if (completed) appTranslatedText("Season download") else appTranslatedText("Finding download sources")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!completed) {
                    LinearProgressIndicator(progress = { status.checked.toFloat() / status.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth())
                    Text(appTranslatedFormat("%1\$s of %2\$s episodes checked", status.checked, status.total))
                }
                Text(appTranslatedFormat("%1\$s queued · %2\$s unavailable", status.queued, status.checked - status.queued))
                if (completed && status.queued == 0) Text(appTranslatedText("The installed sources did not return a downloadable video file for this season."))
            }
        },
        confirmButton = { DialogActionButton(onClick = close) { ActionLabel(if (completed) appTranslatedText("Done") else appTranslatedText("Stop searching")) } },
    )
}

@Composable
internal fun rememberSeasonDownload(downloads: DownloadRepository): SeasonDownloadQueue {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var pending by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val start = pending
        pending = null
        start?.invoke()
    }
    val queue = androidx.compose.runtime.remember(scope, context) { SeasonDownloadQueue(scope, DownloadNotifications(context)) }
    androidx.compose.runtime.SideEffect {
        queue.requestNotifications = { start ->
            if (downloads.shouldRequestNotifications()) {
                pending = start
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (pending == null) start()
        }
    }
    return queue
}

internal class SeasonDownloadQueue(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val notifications: DownloadNotifications,
) {
    private val status = androidx.compose.runtime.mutableStateOf<SeasonDownloadStatus?>(null)
    private var showProgress by androidx.compose.runtime.mutableStateOf(false)
    val visibleStatus: SeasonDownloadStatus? get() = status.value.takeIf { showProgress }
    private var job: kotlinx.coroutines.Job? = null
    private var notificationId: Int? = null
    var requestNotifications: (() -> Unit) -> Unit = { it() }

    fun <T> start(title: String, episodes: List<T>, enqueue: suspend (T) -> Boolean) {
        if (job?.isActive == true) {
            showProgress = true
            return
        }
        if (episodes.isEmpty()) return
        requestNotifications { begin(title, episodes, enqueue) }
    }

    private fun <T> begin(title: String, episodes: List<T>, enqueue: suspend (T) -> Boolean) {
        if (job?.isActive == true) return
        val id = nextNotification.getAndIncrement()
        notificationId = id
        status.value = SeasonDownloadStatus(episodes.size)
        showProgress = true
        job = scope.launch {
            try {
                notifications.season(id, title, SeasonDownloadStatus(episodes.size))
                var queued = 0
                for ((index, episode) in episodes.withIndex()) {
                    if (kotlinx.coroutines.withTimeoutOrNull(75_000) { tmdbLookup { enqueue(episode) } } == true) queued++
                    val progress = SeasonDownloadStatus(episodes.size, index + 1, queued)
                    status.value = progress
                    if (progress.checked < progress.total) notifications.season(id, title, progress)
                }
            } finally {
                notifications.dismiss(id)
                if (notificationId == id) notificationId = null
            }
        }
    }

    private companion object {
        val nextNotification = java.util.concurrent.atomic.AtomicInteger(-30_000)
    }

    fun hideProgress() { showProgress = false }

    fun close() {
        hideProgress()
        job?.cancel()
        notificationId?.let(notifications::dismiss)
        status.value = null
    }
}

internal suspend fun DownloadRepository.enqueueFromUpdates(
    resolve: suspend (publish: (MediaItem, List<StreamResult>) -> Unit) -> Unit,
): Boolean {
    val tried = mutableSetOf<Triple<String, String, Map<String, String>>>()
    return channelFlow<Pair<MediaItem, List<StreamResult>>> {
        resolve { item, streams ->
            val candidates = streams.filter(StreamResult::isDownloadCandidate)
                .filter { tried.add(it.sourceChoiceKey()) }
            if (candidates.isNotEmpty()) trySend(item to candidates)
        }
    }.buffer(Channel.UNLIMITED).firstOrNull { (item, streams) ->
        enqueueBest(item, streams, maxCandidates = streams.size)
    } != null
}

@Composable
internal fun SeasonDownloadAction(
    title: String,
    episodes: List<MediaEpisode>,
    downloads: DownloadRepository,
    modifier: Modifier = Modifier,
    queue: SeasonDownloadQueue,
    enqueue: (suspend (MediaEpisode) -> Boolean)? = null,
    resolve: suspend (MediaEpisode, (MediaItem, List<StreamResult>) -> Unit) -> Unit,
) {
    val targets = episodes.filter { it.url.isNotBlank() }.distinctBy { it.url }.take(50)
    if (targets.isEmpty()) return
    var confirm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) {
        SeasonDownloadButton { confirm = true }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(appTranslatedText("Download season")) },
        text = { Text(appTranslatedFormat("Find downloadable sources for up to %1\$s episodes.", targets.size)) },
        confirmButton = {
            DialogActionButton(onClick = {
                confirm = false
                queue.start(title, targets) { episode ->
                    enqueue?.invoke(episode) ?: downloads.enqueueFromUpdates { publish ->
                        resolve(episode, publish)
                    }
                }
            }) { ActionLabel(appTranslatedText("Find and queue")) }
        },
        dismissButton = { DialogActionButton(onClick = { confirm = false }) { ActionLabel(appTranslatedText("Cancel")) } },
    )
}

@Composable
internal fun SeasonDownloadButton(start: () -> Unit) {
    TextButton(onClick = start, modifier = Modifier.tvFocusHighlight()) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_action_download), null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        ActionLabel(appTranslatedText("Download season"))
    }
}
