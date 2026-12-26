package com.devxrohan.nuvora

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal data class ProviderLinkKey(
    val title: String,
    val providers: List<Pair<String, Long>>,
    val season: Int?,
    val episode: Int?,
    val token: String?,
    val filterExplicit: Boolean,
)

internal class ProviderLinkScan {
    data class Progress(val streams: List<StreamResult> = emptyList(), val running: Boolean = true)

    val log = DiscoveryLog()
    private val progress = MutableStateFlow(Progress())
    val state = progress.asStateFlow()
    private var finishedAt = 0L
    private var job: Job? = null

    fun fresh(): Boolean {
        val value = state.value
        if (value.running) return true
        val ttl = when {
            value.streams.isEmpty() -> 20_000L
            value.streams.any(StreamResult::mayExpireQuickly) -> 75_000L
            else -> 10 * 60_000L
        }
        return android.os.SystemClock.elapsedRealtime() - finishedAt < ttl
    }

    fun start(discovery: DetailDiscovery, title: TmdbTitle, episode: MediaEpisode?, refresh: Boolean) {
        job = discovery.scope.launch(Dispatchers.IO) {
            try {
                discovery.findProviderLinks(title, episode, refresh, log) { links ->
                    progress.value = Progress(links)
                }
            } finally {
                finishedAt = android.os.SystemClock.elapsedRealtime()
                progress.value = progress.value.copy(running = false)
            }
        }
    }

    suspend fun collectLinks(emit: (List<StreamResult>) -> Unit): List<StreamResult> =
        state.onEach { emit(it.streams) }.first { !it.running }.streams

    fun cancel() { job?.cancel() }
}

private fun DetailDiscovery.linkKey(title: TmdbTitle, episode: MediaEpisode?): ProviderLinkKey {
    val match = providerCatalog.matchKey(title, providers)
    val identity = if (title.id > 0) match.titleKey else match.titleKey + ":" + foldForSearch(title.title)
    return ProviderLinkKey(identity, match.providers, episode?.season, episode?.episode,
        episode?.takeIf { it.episode <= 0 || title.id <= 0 }?.url, settings.filterExplicitContent)
}

internal fun ExploreDiscoveryCache.providerLinks(
    discovery: DetailDiscovery, title: TmdbTitle, episode: MediaEpisode?, refresh: Boolean = false,
): ProviderLinkScan {
    val key = discovery.linkKey(title, episode)
    synchronized(providerScans) {
        val previous = providerScans.get(key)
        if (!refresh && previous != null && (previous.fresh() || previous.state.value.streams.isNotEmpty())) {
            return previous
        }
        previous?.cancel()
        return ProviderLinkScan().also {
            providerScans.put(key, it)
            it.start(discovery, title, episode, refresh)
        }
    }
}

private suspend fun DetailDiscovery.findProviderLinks(
    title: TmdbTitle, episode: MediaEpisode?, refresh: Boolean, log: DiscoveryLog, publish: (List<StreamResult>) -> Unit,
) = supervisorScope {
    val catalog = providerCatalog
    val key = catalog.matchKey(title, providers)
    val searchSlots = Semaphore(4)
    val extractionSlots = Semaphore(3)
    val matches = mutableListOf<ProviderTitle>()
    val links = linkedMapOf<Triple<String, String, Map<String, String>>, StreamResult>()
    val jobs = providers.distinctBy(ProviderRef::key).map { provider ->
        launch {
            val tried = mutableSetOf<String>()
            val name = provider.name
            log.record(name, "Searching")
            suspend fun <T> attempt(stage: String, task: suspend () -> T): T? = try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.failure(name, stage, error)
                null
            }
            suspend fun resolve(query: String): Boolean {
                val found = searchSlots.withPermit {
                    val results = attempt("Search") { catalog.search(provider, query, refresh) }
                        ?: return@withPermit emptyList()
                    val grouped = results.groupBy {
                        if (settings.filterExplicitContent && hasExplicitCatalogContent(it)) "Filtered content"
                        else rejectedListing(title, it, episode)
                    }
                    val accepted = grouped[null].orEmpty()
                    log.record(name, "Search: ${results.size} · Matched: ${accepted.size}")
                    for ((reason, listings) in grouped) {
                        if (reason == null) continue
                        val examples = listings.take(5).joinToString(" | ") { listing ->
                            listing.name.replace(Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE), "").take(80)
                        }
                        log.record(name, "Rejected: ${listings.size} · $reason · $examples")
                    }
                    accepted
                }
                synchronized(matches) { matches.addAll(found.filter { matchingProviderTitle(title, it) }) }
                var matchedEpisode = false
                for (candidate in found) {
                    if (!tried.add(candidate.key)) continue
                    val detail = extractionSlots.withPermit {
                        attempt("Detail") { catalog.details(candidate, refresh = refresh) }
                    } ?: continue
                    if (settings.filterExplicitContent && hasExplicitCatalogContent(detail.item)) continue
                    val tokens = if (episode == null) listOfNotNull(detail.movieData?.takeIf(String::isNotBlank))
                        else detail.episodeTokens(episode)
                    if (tokens.isEmpty()) {
                        log.record(name, if (episode == null) "Missing movie data" else
                            "No episode match · S${episode.season} E${episode.episode} · ${detail.item.episodes.size} episodes returned")
                        continue
                    }
                    matchedEpisode = true
                    log.record(name, "Extracting ${tokens.size} source token(s)")
                    for (token in tokens) {
                        val streams = extractionSlots.withPermit {
                            attempt("Extraction") { catalog.sources(candidate, token, refresh, log) }
                        } ?: continue
                        log.result(name, streams)
                        if (streams.isEmpty()) log.record(name, "Provider returned no links")
                        synchronized(links) {
                            val before = links.size
                            val playable = streams.filter(StreamResult::canPlayInApp)
                            playable.forEach { stream ->
                                links.putIfAbsent(stream.sourceChoiceKey(), stream)
                            }
                            val added = links.size - before
                            if (added != playable.size) log.record(name, "Duplicate links: ${playable.size - added}")
                            if (added > 0) publish(links.values.toList())
                        }
                    }
                }
                return matchedEpisode
            }
            var found = resolve(title.title)
            val original = title.originalTitle?.takeUnless { foldForSearch(it) == foldForSearch(title.title) }
            if (!found && original != null) found = resolve(original)
            if (!found && episode != null && episode.season > 0) {
                resolve("${title.title} Season ${episode.season}")
            }
        }
    }
    jobs.forEach { it.join() }
    if (matches.isNotEmpty()) catalog.storeMatches(key, matches.distinctBy(ProviderTitle::key))
}

private suspend fun <T> providerAttempt(timeout: Long? = null, request: suspend () -> T): T? =
    try { if (timeout == null) request() else withTimeoutOrNull(timeout) { request() } }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }

private fun DetailDiscovery.rank(links: List<StreamResult>) =
    orderDiscoverySources(links, quality, settings.qualityFilter, settings.audioLanguage)

@Composable
internal fun ProviderLinkPanel(
    discovery: DetailDiscovery, item: MediaItem, title: TmdbTitle, existingMedia: AddonMedia?,
    selection: DiscoveryEpisodes?, foreground: Boolean, resume: HistoryItem?,
) {
    val cache = LocalExploreDiscoveryCache.current
    val episode = selection?.episode
    val waiting = selection != null && episode == null
    val available = discovery.providers.isNotEmpty()
    val key = discovery.linkKey(title, episode)
    var scan by remember(key) {
        mutableStateOf(cache.providerScans.get(key)?.takeIf { it.fresh() || it.state.value.streams.isNotEmpty() })
    }
    val active = scan
    val progress = if (active == null) null else active.state.collectAsState().value
    val streams by rememberLinkPresentation(
        identity = listOf(key, discovery.quality, discovery.settings.qualityFilter, discovery.settings.audioLanguage),
        input = progress?.streams.orEmpty(),
        initial = emptyList<StreamResult>(),
    ) { discovery.rank(it) }
    LaunchedEffect(key, foreground, resume, waiting) {
        if (foreground && available && !waiting && resume != null && scan == null) {
            scan = cache.providerLinks(discovery, title, episode)
        }
    }
    StreamDiscoveryCard(
        name = appStringResource(R.string.source_discovery_find_providers),
        findingLabel = R.string.source_discovery_finding_providers,
        item = item, artwork = discovery.artwork, streams = streams,
        loading = progress?.running == true,
        emptyMessage = when {
            !available -> appStringResource(R.string.catalog_no_cloudstream_providers)
            waiting -> appStringResource(R.string.app_text_select) + " · " + appStringResource(R.string.source_discovery_episode)
            else -> appStringResource(R.string.app_text_no_playable_link_found)
        },
        icon = { link -> discovery.providers.firstOrNull { it.name == link.providerName }?.iconUrl },
        requested = active != null,
        find = if (available && !waiting && foreground) ({
            scan = cache.providerLinks(discovery, title, episode, refresh = active != null)
        }) else null,
        selection = selection,
        resumeKey = resume?.timestamp,
    ) { picked, recoveryOrder ->
        if (episode != null) cache.selectEpisode("cloudstream", item.url, episode)
        val base = item.copy(syncData = item.syncData - "catalogLinkPage" + mapOf("nuvoraDiscovery" to "cloudstream", "catalogSourcePanel" to "true"))
        val target = episode?.let { episodeMediaItem(base, it) } ?: base
        suspend fun load(ep: MediaEpisode, emit: (List<StreamResult>) -> Unit): List<StreamResult> =
            cache.providerLinks(discovery, title, ep).collectLinks { emit(discovery.rank(it)) }
        discovery.play(PlaybackLaunch(
            target, picked, recoveryOrder, initialEpisode = episode, episodeProgressParentUrl = item.parentPlaybackUrl,
            skipFindingScreen = true, preferNextSourceOnStartup = true, episodeListComplete = false,
            providerScan = active,
            catalogFallback = { ep, emit -> discovery.fallbackLinks(title, item, existingMedia, ep, emit = emit) },
            resolveEpisodeSources = if (episode == null) null else ({ ep -> load(ep) {} }),
            streamEpisodeSources = if (episode == null) null else ::load,
        ))
    }
}

internal suspend fun DetailDiscovery.fallbackLinks(
    title: TmdbTitle, item: MediaItem, existingMedia: AddonMedia?, episode: MediaEpisode?,
    log: DiscoveryLog? = null,
    emit: (List<StreamResult>) -> Unit,
) = supervisorScope {
    val scrapers = nuvio.repositories.value.sourceScrapers(title.kind).sortedByDescending { nuvio.sourceUsage(it.second.id) }
    val owner = addons.installed.value.firstOrNull { it.enabled && it.hasResource("stream") }
    if (scrapers.isEmpty()) log?.record("Nuvio", "No enabled scrapers for this title")
    if (owner == null) log?.record("Stremio", "No enabled stream add-ons")
    if (scrapers.isNotEmpty()) launch {
        providerAttempt(25_000L) {
            val mapped = artwork.resolveNuvioTitle(title, settings.nuvioTmdbKey) ?: run {
                log?.record("Nuvio", "Missing TMDB match")
                return@providerAttempt
            }
            discoverNuvioLinks(nuvio, runtime, scrapers, mapped, episode, settings.nuvioTmdbKey, workers = 2, log = log) {
                if (it.streams.isNotEmpty()) emit(rank(it.streams.filter(StreamResult::canPlayInApp)))
            }
        }
    }
    if (owner != null) launch {
        if (scrapers.isNotEmpty()) delay(if (log == null) 800L else 220L)
        providerAttempt(25_000L) {
            val media = existingMedia ?: resolveStremioMedia(title, item, owner, artwork,
                settings.tmdbKey, settings.exploreLanguage) ?: run {
                log?.record("Stremio", "Missing compatible title ID")
                return@providerAttempt
            }
            if (settings.filterExplicitContent && hasExplicitCatalogContent(media)) return@providerAttempt
            val token = when {
                episode == null -> media.id
                existingMedia != null -> episode.url
                else -> "${media.id}:${episode.season}:${episode.episode}"
            }
            addons.allSources(media, token, episode?.season, episode?.episode, workers = 2, log = log,
                onProgress = { _, _, links ->
                    if (links.isNotEmpty()) emit(rank(links.filter(StreamResult::canPlayInApp)))
                })
        }
    }
    Unit
}
