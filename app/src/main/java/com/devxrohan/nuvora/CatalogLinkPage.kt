package com.devxrohan.nuvora

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

internal enum class CatalogSource(val label: String) {
    Cloudstream("Cloudstream"), Nuvio("Nuvio"), Stremio("Stremio")
}

internal fun StreamResult.catalogSource(): CatalogSource = when {
    addonOrigin == null -> CatalogSource.Cloudstream
    addonOrigin.startsWith("nuvio:") -> CatalogSource.Nuvio
    else -> CatalogSource.Stremio
}

internal class CatalogLinkPage(
    private val discovery: DetailDiscovery,
    private val cache: ExploreDiscoveryCache,
    private val title: TmdbTitle,
    private val parent: MediaItem,
    val episode: MediaEpisode?,
    private val position: Long? = null,
    private val existingMedia: AddonMedia? = null,
) {
    val item = episode?.let { episodeMediaItem(parent, it) } ?: parent

    fun sources(target: MediaEpisode?, refresh: Boolean = false, diagnostics: DiscoveryLog = DiscoveryLog()): Flow<List<StreamResult>> {
        val batches = channelFlow<List<StreamResult>> {
            if (discovery.providers.isNotEmpty()) launch {
                val scan = cache.providerLinks(discovery, title, target, refresh)
                scan.collectLinks { if (it.isNotEmpty()) trySend(it) }
            } else diagnostics.record("Cloudstream", "No installed providers")
            launch {
                discovery.fallbackLinks(title, parent, existingMedia, target, diagnostics) { trySend(it) }
            }
        }.buffer(Channel.UNLIMITED)
        return flow {
            val all = linkedMapOf<Triple<String, String, Map<String, String>>, StreamResult>()
            batches.collect { batch ->
                val before = all.size
                batch.forEach { all.putIfAbsent(it.sourceChoiceKey(), it) }
                if (all.size != before) emit(all.values.toList())
            }
        }.flowOn(Dispatchers.Default).buffer(Channel.CONFLATED)
    }

    fun launch(picked: StreamResult, candidates: List<StreamResult>): PlaybackLaunch {
        val origin = picked.catalogSource().name.lowercase()
        val playbackItem = item.copy(syncData = item.syncData + mapOf(
            "nuvoraDiscovery" to origin, "catalogSourcePanel" to "true",
            "catalogLinkPage" to "true",
        ))
        suspend fun load(next: MediaEpisode, emit: (List<StreamResult>) -> Unit): List<StreamResult> {
            var links = emptyList<StreamResult>()
            sources(next, diagnostics = DiscoveryLog()).collect { batch ->
                links = batch
                emit(batch)
            }
            return links
        }
        return PlaybackLaunch(playbackItem, picked, candidates, initialEpisode = episode,
            episodeProgressParentUrl = parent.parentPlaybackUrl, episodeListComplete = false,
            startPositionMs = position, explicitResume = position != null,
            skipFindingScreen = true, preferNextSourceOnStartup = true,
            resolveEpisodeSources = if (episode == null) null else ({ next -> load(next) {} }),
            streamEpisodeSources = if (episode == null) null else ::load,
        )
    }
}

internal suspend fun DownloadRepository.enqueueCatalogSources(
    page: CatalogLinkPage,
    quality: QualityPreference,
    filter: QualityFilterMode,
    audioLanguage: String,
): Boolean = kotlinx.coroutines.coroutineScope {
    val first = kotlinx.coroutines.CompletableDeferred<Unit>()
    var latest = emptyList<StreamResult>()
    val scan = launch {
        try {
            page.sources(page.episode).collect { streams ->
                latest = streams.filter(StreamResult::isDownloadCandidate)
                if (latest.isNotEmpty()) first.complete(Unit)
            }
        } finally {
            first.complete(Unit)
        }
    }
    try {
        kotlinx.coroutines.withTimeoutOrNull(25_000L) { first.await() }
        if (latest.isEmpty()) return@coroutineScope false
        // Give other providers a short chance to supply the preferred quality or language.
        kotlinx.coroutines.withTimeoutOrNull(4_000L) { scan.join() }
        val candidates = orderDownloadSources(latest, quality, filter, audioLanguage)
        enqueueBest(page.item, candidates, maxCandidates = candidates.size)
    } finally {
        scan.cancel()
    }
}
