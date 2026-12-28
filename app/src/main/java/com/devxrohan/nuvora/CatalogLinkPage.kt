package com.devxrohan.nuvora

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class CatalogSource(val label: String) {
    Cloudstream("Cloudstream"), Nuvio("Nuvio"), Stremio("Stremio")
}

internal suspend fun Flow<Pair<List<StreamResult>, Boolean>>.firstCatalogPlaybackBatch(
    preference: QualityPreference,
): List<StreamResult> {
    suspend fun matches(streams: List<StreamResult>) = withContext(Dispatchers.Default) {
        streams.any { it.matchesPreferredQuality(preference) }
    }
    val (initial, finished) = first { (streams, done) -> done || streams.isNotEmpty() }
    if (finished || preference == QualityPreference.any || matches(initial)) return initial
    // Allow another provider batch to arrive without waiting for the whole scan.
    return withTimeoutOrNull(700L) {
        first { (streams, done) -> done || matches(streams) }.first.ifEmpty { initial }
    } ?: initial
}

internal fun StreamResult.catalogSource(): CatalogSource = when {
    addonOrigin == null -> CatalogSource.Cloudstream
    addonOrigin.startsWith("nuvio:") -> CatalogSource.Nuvio
    else -> CatalogSource.Stremio
}

internal class CatalogSearchBudget {
    private val scrolling = MutableStateFlow(false)

    fun setScrolling(value: Boolean) { scrolling.value = value }

    suspend fun <T> run(
        cloudstream: Boolean = false, extraction: Boolean = false, block: suspend () -> T,
    ): T {
        val slots = when {
            !cloudstream -> addonSlots
            extraction -> cloudExtractionSlots
            else -> cloudSearchSlots
        }
        while (true) {
            if (!cloudstream) scrolling.first { !it }
            slots.acquire()
            try {
                if (cloudstream || !scrolling.value) return block()
            } finally {
                slots.release()
            }
        }
    }

    private companion object {
        val cloudSearchSlots = Semaphore(4)
        val cloudExtractionSlots = Semaphore(3)
        val addonSlots = Semaphore(2)
    }
}

internal class CatalogLinkPage(
    private val discovery: DetailDiscovery,
    private val cache: ExploreDiscoveryCache,
    private val title: TmdbTitle,
    private val parent: MediaItem,
    val episode: MediaEpisode?,
    private val position: Long? = null,
    private val existingMedia: AddonMedia? = null,
    private val animeEpisodes: (suspend () -> List<MediaEpisode>)? = null,
    val resumeHistory: HistoryItem? = null,
) {
    val budget = CatalogSearchBudget()
    val hasInlineStremioSources get() = existingMedia?.inlineStreamRows?.isNotEmpty() == true
    fun hasNuvioSources(repositories: List<NuvioManifest>) = repositories.sourceScrapers(title.kind).isNotEmpty()
    private val sourceLimit = catalogSourceLimit(discovery.settings.catalogSourceLimit)
    private val priority = discovery.settings.catalogSourcePriority
    private val language = discovery.settings.exploreLanguage
    private val apiKey = discovery.settings.tmdbKey
    private val initialEpisodes = parent.episodes.ifEmpty {
        val season = episode?.season ?: return@ifEmpty emptyList()
        if (existingMedia != null || title.anilist) emptyList()
        else discovery.artwork.cachedEpisodes(title, season, apiKey, language).orEmpty()
            .map { catalogSourceEpisode(TmdbSeason(season, ""), it) }
    }
    val item = episode?.let { episodeMediaItem(parent.copy(episodes = initialEpisodes.ifEmpty { listOf(it) }), it) }
        ?: parent

    private suspend fun loadEpisodes(): List<MediaEpisode> {
        val startingEpisode = episode ?: return emptyList()
        if (initialEpisodes.isNotEmpty()) return initialEpisodes
        existingMedia?.let { media ->
            return discovery.addons.describe(media).second.map(AddonEpisode::toMediaEpisode)
        }
        if (title.anilist) return animeEpisodes?.invoke().orEmpty()
        if (title.id <= 0 || !hasTmdbCatalog(apiKey)) return emptyList()
        val season = TmdbSeason(startingEpisode.season, "")
        return discovery.artwork.episodes(title, season.number, apiKey, language).map { catalogSourceEpisode(season, it) }
    }

    fun cloudstreamSources(
        target: MediaEpisode?, refresh: Boolean = false, diagnostics: DiscoveryLog = DiscoveryLog(),
    ): Flow<List<StreamResult>> = channelFlow {
        val available = try {
            discovery.providersForLinks()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            diagnostics.failure("Cloudstream", "Provider restore", error)
            return@channelFlow
        }
        if (available.providers.isEmpty()) {
            diagnostics.record("Cloudstream", "No installed providers")
            return@channelFlow
        }
        cache.providerLinks(available, title, target, refresh, budget).collectLinks { trySend(it) }
    }.flowOn(Dispatchers.IO).buffer(Channel.CONFLATED)

    fun sources(target: MediaEpisode?, refresh: Boolean = false, diagnostics: DiscoveryLog = DiscoveryLog()): Flow<List<StreamResult>> {
        return channelFlow {
            val updates = Channel<Unit>(Channel.CONFLATED)
            val links = linkedMapOf<Triple<String, String, Map<String, String>>, StreamResult>()
            val counts = mutableMapOf<CatalogSource, Int>()
            var preferredFinished = priority == CatalogSourcePriority.Balanced
            fun finished(source: CatalogSource) {
                synchronized(links) {
                    if (priority.prefers(source)) {
                        preferredFinished = true
                        updates.trySend(Unit)
                    }
                }
            }
            fun add(batch: List<StreamResult>) {
                synchronized(links) {
                    val previousSize = links.size
                    val ordered = if (priority == CatalogSourcePriority.Balanced) batch else
                        batch.sortedBy { if (priority.prefers(it.catalogSource())) 0 else 1 }
                    for (stream in ordered) {
                        val source = stream.catalogSource()
                        if ((counts[source] ?: 0) >= sourceLimit) continue
                        if (links.putIfAbsent(stream.sourceChoiceKey(), stream) == null) {
                            counts[source] = (counts[source] ?: 0) + 1
                        }
                    }
                    if (links.size != previousSize) updates.trySend(Unit)
                }
            }
            val scan = launch {
                try {
                    coroutineScope {
                        launch {
                            if (priority != CatalogSourcePriority.Balanced && !priority.prefers(CatalogSource.Cloudstream)) delay(800)
                            try {
                                var delivered = 0
                                cloudstreamSources(target, refresh, diagnostics).collect { snapshot ->
                                    add(snapshot.subList(delivered, snapshot.size))
                                    delivered = snapshot.size
                                }
                            } finally { finished(CatalogSource.Cloudstream) }
                        }
                        launch {
                            discovery.fallbackLinks(title, parent, existingMedia, target, diagnostics,
                                budget = budget,
                                onSourceFinished = ::finished, emit = ::add)
                        }
                    }
                } finally {
                    updates.close()
                }
            }
            var published = emptyList<StreamResult>()
            for (update in updates) {
                val snapshot = synchronized(links) {
                    selectCatalogLinks(links.values.toList(), priority, sourceLimit, preferredFinished)
                }
                if (snapshot == published) continue
                published = snapshot
                send(snapshot)
                if (snapshot.size >= sourceLimit) {
                    scan.cancel()
                    break
                }
                delay(160)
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
            val limit = catalogSourceLimit(discovery.settings.catalogSourceLimit)
            sources(next, diagnostics = DiscoveryLog()).firstOrNull { batch ->
                links = batch.take(limit)
                emit(links)
                batch.size >= limit
            }
            return links
        }
        return PlaybackLaunch(playbackItem, picked, candidates, initialEpisode = episode,
            catalogResumeHistory = resumeHistory,
            episodeProgressParentUrl = parent.parentPlaybackUrl, episodeListComplete = false,
            startPositionMs = position, explicitResume = position != null,
            skipFindingScreen = true, preferNextSourceOnStartup = true,
            hydrateEpisodes = if (episode != null && initialEpisodes.isEmpty()) ::loadEpisodes else null,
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
