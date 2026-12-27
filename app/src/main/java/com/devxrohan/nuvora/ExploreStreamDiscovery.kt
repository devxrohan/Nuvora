package com.devxrohan.nuvora

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal class ExploreDiscoveryCache {
    private val results = android.util.LruCache<List<Any?>, DiscoveryResult>(24)
    val providerScans = android.util.LruCache<ProviderLinkKey, ProviderLinkScan>(12)
    val sourceSections = android.util.LruCache<Triple<String, String?, String?>,
        Pair<List<StreamResult>, List<LinkQualitySection>>>(12)
    private val collapsedPanels = android.util.LruCache<Pair<String, Int>, Boolean>(96)
    private val seasons = android.util.LruCache<Pair<String, String>, Int>(48)
    private val episodes = android.util.LruCache<Triple<String, String, Int>, String>(96)

    fun isPanelCollapsed(item: String, panel: Int): Boolean = collapsedPanels.get(item to panel) == true
    fun setPanelCollapsed(item: String, panel: Int, collapsed: Boolean) {
        if (collapsed) collapsedPanels.put(item to panel, true) else collapsedPanels.remove(item to panel)
    }

    fun season(owner: String, title: String): Int? = seasons.get(owner to title)
    fun selectSeason(owner: String, title: String, season: Int) { seasons.put(owner to title, season) }
    fun episode(owner: String, title: String, season: Int): String? = episodes.get(Triple(owner, title, season))
    fun selectEpisode(owner: String, title: String, episode: MediaEpisode) {
        selectSeason(owner, title, episode.season)
        episodes.put(Triple(owner, title, episode.season), episode.url)
    }

    fun read(key: List<Any?>): DiscoveryResult? = results.get(key)?.takeIf {
        android.os.SystemClock.elapsedRealtime() - it.savedAt < 10 * 60_000L
    }

    fun write(key: List<Any?>, result: DiscoveryResult) { results.put(key, result) }

    fun stopUnobservedProviderScans() {
        providerScans.snapshot().values.forEach(ProviderLinkScan::cancelIfUnobserved)
    }
}

internal fun nuvioDiscoveryKey(itemUrl: String, episode: MediaEpisode?, versions: List<Any?>, key: String) =
    listOf("nuvio", itemUrl, episode?.url?.takeIf { episode.episode <= 0 }, episode?.season, episode?.episode, versions, key)

internal fun stremioDiscoveryKey(
    itemUrl: String, episode: MediaEpisode?, versions: List<Any?>, key: String, language: String, filter: Boolean,
) = listOf("stremio", itemUrl, episode?.url?.takeIf { episode.episode <= 0 }, episode?.season,
    episode?.episode, versions, key, language, filter)

internal data class DiscoveryResult(
    val streams: List<StreamResult> = emptyList(),
    val message: String? = null,
    val nuvioTitle: TmdbTitle? = null,
    val stremioMedia: AddonMedia? = null,
    val savedAt: Long = android.os.SystemClock.elapsedRealtime(),
)

internal val LocalExploreDiscoveryCache = staticCompositionLocalOf<ExploreDiscoveryCache> {
    error("Explore discovery requires a session cache")
}

internal data class DiscoveryEpisodes(
    val seasons: List<Int>,
    val season: Int?,
    val episodes: List<MediaEpisode>,
    val episode: MediaEpisode?,
    val selectSeason: (Int) -> Unit,
    val selectEpisode: (MediaEpisode) -> Unit,
)

@Composable
private fun DiscoveryEpisodeControls(selection: DiscoveryEpisodes) {
    var pickEpisode by remember { mutableStateOf(false) }
    var pickSeason by remember { mutableStateOf(false) }
    val selectedEpisode = selection.episode
    val selectedSeason = selection.season
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f)),
    ) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            DiscoveryPickerField(
                label = appStringResource(R.string.source_discovery_episode),
                value = selectedEpisode?.let(::discoveryEpisodeLabel) ?: "—",
                modifier = Modifier.weight(1.6f),
                open = if (selection.episodes.size > 1) ({ pickEpisode = true }) else null,
            )
            VerticalDivider(Modifier.padding(vertical = 12.dp).fillMaxHeight(), color = colors.outlineVariant.copy(alpha = .6f))
            DiscoveryPickerField(
                label = appStringResource(R.string.ui_season),
                value = if (selectedSeason == null) "—" else discoverySeasonLabel(selectedSeason),
                modifier = Modifier.weight(1f),
                open = if (selection.seasons.size > 1) ({ pickSeason = true }) else null,
            )
        }
    }
    if (pickEpisode && selectedEpisode != null) ChoiceDialog(
        appStringResource(R.string.ui_episodes),
        selection.episodes.map { it.url to discoveryEpisodeLabel(it) },
        selectedEpisode.url,
        close = { pickEpisode = false },
    ) { token ->
        selection.episodes.firstOrNull { it.url == token }?.let(selection.selectEpisode)
    }
    if (pickSeason && selectedSeason != null) ChoiceDialog(
        appStringResource(R.string.ui_season),
        selection.seasons.map { it.toString() to discoverySeasonLabel(it) },
        selectedSeason.toString(),
        close = { pickSeason = false },
    ) { value ->
        value.toIntOrNull()?.let(selection.selectSeason)
    }
}

@Composable
private fun DiscoveryPickerField(label: String, value: String, modifier: Modifier, open: (() -> Unit)?) {
    val action = if (open == null) Modifier else Modifier
        .tvFocusHighlight(MaterialTheme.shapes.medium)
        .clickable(role = Role.Button, onClick = open)
    Row(modifier.heightIn(min = 56.dp).then(action).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (open != null) Icon(painterResource(R.drawable.ic_action_chevron), null, Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun discoverySeasonLabel(season: Int): String =
    if (season > 0) appStringResource(R.string.ui_season_number, season) else appStringResource(R.string.ui_extra_special_episodes)

@Composable
internal fun StreamDiscoveryCard(
    name: String,
    findingLabel: Int,
    item: MediaItem,
    artwork: TmdbService,
    streams: List<StreamResult>,
    loading: Boolean,
    emptyMessage: String,
    icon: (StreamResult) -> String?,
    requested: Boolean,
    find: (() -> Unit)?,
    selection: DiscoveryEpisodes?,
    play: (StreamResult, List<StreamResult>) -> Unit,
) {
    val linkListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val detailList = LocalDetailListState.current
    val icons = remember(item.url) { LinkProviderIcons() }
    val stableStreams by rememberLinkPresentation(
        identity = item.url to selection?.episode?.url, input = streams, initial = streams,
        deferWhileScrolling = linkListState,
        navigationPaused = { detailList?.isScrollInProgress == true },
    ) { it }
    val groups = remember(stableStreams) { stableStreams.groupBy(StreamResult::linkProviderKey) }
    var provider by rememberSaveable(item.url, selection?.episode?.url) { mutableStateOf<String?>(null) }
    val selectedProvider = provider?.takeIf(groups::containsKey)
    val visibleSources = if (selectedProvider == null) stableStreams else groups.getValue(selectedProvider)
    val cache = LocalExploreDiscoveryCache.current
    var expanded by rememberSaveable(item.url, findingLabel) {
        mutableStateOf(!cache.isPanelCollapsed(item.url, findingLabel))
    }
    val sectionKey = Triple(item.url, selection?.episode?.url, "$findingLabel:" + selectedProvider.orEmpty())
    val initialSections = remember(sectionKey) {
        cache.sourceSections.get(sectionKey)?.takeIf { it.first == visibleSources }
            ?: (visibleSources to groupDiscoveryLinks(visibleSources))
    }
    val sections by rememberLinkPresentation(
        identity = sectionKey,
        input = visibleSources,
        initial = initialSections,
        deferWhileScrolling = linkListState,
        navigationPaused = { detailList?.isScrollInProgress == true },
        onPresentation = { cache.sourceSections.put(sectionKey, it) },
    ) { links -> links to groupDiscoveryLinks(links) }
    val groupedSections = sections.second
    val recoveryOrder = remember(groupedSections, stableStreams) {
        (groupedSections.flatMap(LinkQualitySection::streams) + stableStreams).distinctBy(StreamResult::sourceChoiceKey)
    }
    SourceSectionCard(name, stableStreams.size.takeIf { it > 0 }?.toString(), tonal = true, collapsible = true,
        expanded = expanded, onExpandedChange = { open ->
            expanded = open
            cache.setPanelCollapsed(item.url, findingLabel, !open)
        }) {
        selection?.let { DiscoveryEpisodeControls(it) }
        if (find != null) {
            DiscoveryActionButton(
                label = appStringResource(when {
                    loading -> findingLabel
                    streams.isNotEmpty() -> R.string.source_discovery_refresh_links
                    requested -> R.string.setup_retry
                    findingLabel == R.string.source_discovery_finding_providers -> R.string.source_discovery_find_providers
                    else -> R.string.source_discovery_find_links
                }),
                refresh = requested,
                loading = loading,
                onClick = find,
            )
        } else if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (!loading && streams.isEmpty() && (requested || find == null)) {
            SourceEmptyMessage(localizedDiscoveryMessage(emptyMessage))
        }
        if (groups.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(provider !in groups, onClick = { provider = null }, label = { ActionLabel(appStringResource(R.string.source_discovery_all_sources)) },
                    modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
            }
            items(groups.keys.toList(), key = { it }) { origin ->
                val stream = groups.getValue(origin).first()
                FilterChip(provider == origin, onClick = { provider = origin }, label = { ActionLabel(stream.providerName) },
                    leadingIcon = { ProviderBadge(stream.providerName, icon(stream), artwork, Modifier.size(21.dp)) },
                    modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
            }
        }
        if (groupedSections.isNotEmpty()) LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
            state = linkListState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rankedLinkCards(groupedSections, item, selection?.episode, artwork, icon, icons) { play(it, recoveryOrder) }
        }
    }
}

internal fun catalogSourceEpisode(season: TmdbSeason, episode: TmdbEpisode) = MediaEpisode(
    name = episode.name, url = "${season.number}:${episode.number}", season = season.number, episode = episode.number,
    description = episode.overview, posterUrl = episode.still, headers = emptyMap(), rating = null,
    runtime = episode.runtime, airDate = episode.airDate, airedAt = null, dubStatus = DubStatus.none,
    playbackPolicy = null, streams = emptyList(),
)

private fun discoveryEpisodeLabel(episode: MediaEpisode): String =
    if (episode.episode > 0) "E${episode.episode} · ${episode.name}" else episode.name

internal suspend fun discoverNuvioLinks(
    store: NuvioRepository, runtime: NuvioRuntime, scrapers: List<Pair<NuvioManifest, NuvioScraper>>,
    mapped: TmdbTitle, target: MediaEpisode?, key: String, workers: Int = NUVIO_SCAN_WORKERS,
    log: DiscoveryLog? = null,
    budget: CatalogSearchBudget? = null,
    report: (NuvioSourceProgress) -> Unit,
): List<StreamResult> = scanNuvioSources(scrapers, onProgress = report, workers = workers) { (repo, scraper) ->
    log?.record(scraper.name, "Searching")
    try {
        suspend fun load() = runtime.sources(store.code(repo, scraper), scraper, mapped, target?.season, target?.episode,
            store.options(repo, scraper), key, log = log)
        val sources = if (budget == null) load() else budget.run {
            withTimeoutOrNull(25_000L) { load() }.orEmpty()
        }
        sources.also { log?.result(scraper.name, it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        log?.failure(scraper.name, "Extraction", error)
        throw error
    }
}

@Composable
internal fun rememberNuvioDetailSources(
    title: TmdbTitle,
    item: MediaItem,
    selection: DiscoveryEpisodes?,
    store: NuvioRepository,
    runtime: NuvioRuntime,
    artwork: TmdbService,
    key: String,
    foreground: Boolean,
    quality: QualityPreference,
    settings: SettingsState,
    play: (PlaybackLaunch) -> Unit,
    resume: HistoryItem? = null,
): @Composable () -> Unit {
    val repos by store.repositories.collectAsState()
    val scrapers = remember(repos, title.kind) { repos.sourceScrapers(title.kind) }
    val episode = selection?.episode
    val cache = LocalExploreDiscoveryCache.current
    val scraperVersions = remember(scrapers) { scrapers.map { (repo, scraper) -> repo.url to scraper } }
    fun cacheKeyFor(target: MediaEpisode?) = nuvioDiscoveryKey(item.url, target, scraperVersions, key)
    val cacheKey = cacheKeyFor(episode)
    var request by remember(cacheKey, resume) {
        val matches = resume != null && resume.usesDiscoveryPanel() && if (episode == null) resume.episode == null && resume.item.playbackEpisode == null
            else (resume.episode ?: resume.item.playbackEpisode) == episode.episode &&
                (resume.season ?: resume.item.playbackSeason) == episode.season
        mutableIntStateOf(if (matches && cache.read(cacheKey)?.streams.isNullOrEmpty()) 1 else 0)
    }
    val log = remember(cacheKey, request) { DiscoveryLog() }
    var handled by remember(cacheKey, resume) { mutableIntStateOf(0) }
    var result by remember(cacheKey) { mutableStateOf(cache.read(cacheKey)) }
    var loading by remember(cacheKey) { mutableStateOf(false) }
    fun publish(value: DiscoveryResult) {
        result = value
        cache.write(cacheKey, value)
    }
    suspend fun sources(mapped: TmdbTitle, target: MediaEpisode?, report: (NuvioSourceProgress) -> Unit = {}) =
        discoverNuvioLinks(store, runtime, scrapers, mapped, target, key, log = log, report = report)
    val waitingEpisode = title.kind == "tv" && episode == null
    LaunchedEffect(cacheKey, request, foreground, waitingEpisode, settings.hideFindInPanels) {
        if (foreground) cache.read(cacheKey)?.let { result = it }
        if (settings.hideFindInPanels || !foreground || waitingEpisode || scrapers.isEmpty() || request == handled) return@LaunchedEffect
        handled = request
        loading = true
        try {
            val mapped = result?.nuvioTitle ?: artwork.resolveNuvioTitle(title, key)
            if (mapped == null) publish(DiscoveryResult(message = "Couldn't match this title to TMDB."))
            else sources(mapped, episode) { progress ->
                val playable = progress.streams.filter(StreamResult::canPlayInApp)
                if (playable.isNotEmpty() || !progress.running) {
                    publish(DiscoveryResult(playable, progress.emptyMessage(), nuvioTitle = mapped))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (result?.streams.isNullOrEmpty()) publish(DiscoveryResult(message = "Couldn't load Nuvio links."))
        } finally { loading = false }
    }
    val streams by rememberLinkPresentation(
        identity = listOf(cacheKey, quality, settings.qualityFilter, settings.audioLanguage),
        input = result?.streams.orEmpty(),
        initial = result?.streams.orEmpty(),
    ) { orderDiscoverySources(it, quality, settings.qualityFilter, settings.audioLanguage) }
    return {
        StreamDiscoveryCard("Nuvio · " + appStringResource(R.string.source_discovery_find_links), R.string.catalog_finding_nuvio, item, artwork, streams,
        foreground && loading,
        result?.message ?: when {
            scrapers.isEmpty() -> appStringResource(R.string.app_text_no_scrapers)
            waitingEpisode -> appStringResource(R.string.app_text_select) + " · " + appStringResource(R.string.source_discovery_episode)
            else -> appStringResource(R.string.addons_returned_no_links)
        },
        icon = { stream -> scrapers.firstOrNull { it.second.name == stream.providerName }?.second?.iconUrl },
        requested = result != null,
        find = if (scrapers.isNotEmpty() && !waitingEpisode) ({ request++ }) else null,
        selection = selection,
    ) { picked, recoveryOrder ->
        val mapped = result?.nuvioTitle ?: return@StreamDiscoveryCard
        val base = item.copy(tmdbId = mapped.playbackTmdbId ?: item.tmdbId, imdbId = mapped.imdbId ?: item.imdbId,
            syncData = item.syncData - "catalogLinkPage" + mapOf("nuvoraDiscovery" to "nuvio", "catalogSourcePanel" to "true"))
        val target = episode?.let { episodeMediaItem(base, it) } ?: base
        play(PlaybackLaunch(target, picked, recoveryOrder, initialEpisode = episode,
            episodeProgressParentUrl = item.parentPlaybackUrl,
            skipFindingScreen = true, preferNextSourceOnStartup = true, episodeListComplete = false,
            refreshSources = { ep, _ -> sources(mapped, ep ?: episode) },
            streamEpisodeSources = if (episode == null) null else ({ ep, emit ->
                val streamKey = cacheKeyFor(ep)
                cache.read(streamKey)?.streams?.takeIf { it.isNotEmpty() } ?: sources(mapped, ep) { emit(it.streams) }.also {
                    if (it.isNotEmpty()) cache.write(streamKey, DiscoveryResult(it, nuvioTitle = mapped))
                }
            }),
            resolveEpisodeSources = if (episode != null) ({ ep ->
                val targetKey = cacheKeyFor(ep)
                cache.read(targetKey)?.streams?.takeIf { it.isNotEmpty() } ?: run {
                    sources(mapped, ep).filter(StreamResult::canPlayInApp).also {
                        if (it.isNotEmpty()) cache.write(targetKey, DiscoveryResult(it, nuvioTitle = mapped))
                    }
                }
            }) else null,
        ))
        }
    }
}

internal suspend fun resolveStremioMedia(
    title: TmdbTitle, item: MediaItem, owner: InstalledAddon, artwork: TmdbService, apiKey: String, language: String,
): AddonMedia? {
    val episodic = item.kind !in setOf(MediaKind.movie, MediaKind.livestream)
    val mapped = if (title.playbackTmdbId?.let { it > 0 } != true && item.imdbId == null) {
        try { artwork.resolveNuvioTitle(title, apiKey) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    } else title
    val imdb = item.imdbId ?: mapped?.let {
        try { artwork.catalogImdbId(it, apiKey, language) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    val tmdb = mapped?.playbackTmdbId?.takeIf { it > 0 } ?: item.tmdbId?.takeIf { it > 0 }
    val id = imdb ?: tmdb?.let { "tmdb:$it" } ?: title.id.takeIf { title.anilist && it > 0 }?.let { "anilist:$it" }
    if (id == null) return null
    return AddonMedia(owner, if (!episodic) "movie" else if (title.anilist && imdb == null && tmdb == null) "anime" else "series",
        id, item.copy(imdbId = imdb, tmdbId = tmdb))
}

@Composable
internal fun rememberStremioDetailSources(
    item: MediaItem,
    selection: DiscoveryEpisodes?,
    store: AddonRepository,
    artwork: TmdbService,
    foreground: Boolean,
    catalogTitle: TmdbTitle? = null,
    existingMedia: AddonMedia? = null,
    apiKey: String = "",
    language: String = "",
    quality: QualityPreference,
    settings: SettingsState,
    play: (PlaybackLaunch) -> Unit,
    resume: HistoryItem? = null,
): @Composable () -> Unit {
    val installed by store.installed.collectAsState()
    val addons = remember(installed) { installed.filter { it.enabled && it.hasResource("stream") } }
    val episode = selection?.episode
    val episodic = item.kind !in setOf(MediaKind.movie, MediaKind.livestream)
    val waitingEpisode = episodic && episode == null
    val cache = LocalExploreDiscoveryCache.current
    val filterExplicit = filterExplicitContentEnabled()
    val addonVersions = remember(addons) {
        addons.map { it.address to it.manifest.optString("version") }
    }
    fun cacheKeyFor(target: MediaEpisode?) =
        stremioDiscoveryKey(item.url, target, addonVersions, apiKey, language, filterExplicit)
    val cacheKey = cacheKeyFor(episode)
    var request by remember(cacheKey, resume) {
        val matches = resume != null && resume.usesDiscoveryPanel() && if (episode == null) resume.episode == null && resume.item.playbackEpisode == null
            else (resume.episode ?: resume.item.playbackEpisode) == episode.episode &&
                (resume.season ?: resume.item.playbackSeason) == episode.season
        mutableIntStateOf(if (matches && cache.read(cacheKey)?.streams.isNullOrEmpty()) 1 else 0)
    }
    val log = remember(cacheKey, request) { DiscoveryLog() }
    var handled by remember(cacheKey, resume) { mutableIntStateOf(0) }
    var result by remember(cacheKey) { mutableStateOf(cache.read(cacheKey)) }
    var loading by remember(cacheKey) { mutableStateOf(false) }
    fun publish(media: AddonMedia, streams: List<StreamResult>) {
        val value = DiscoveryResult(streams.filter(StreamResult::canPlayInApp), stremioMedia = media)
        result = value
        cache.write(cacheKey, value)
    }
    fun token(media: AddonMedia, ep: MediaEpisode?): String =
        if (ep == null) media.id else if (existingMedia != null) ep.url else "${media.id}:${ep.season}:${ep.episode}"
    LaunchedEffect(cacheKey, request, foreground, waitingEpisode, settings.hideFindInPanels) {
        if (foreground) cache.read(cacheKey)?.let { result = it }
        if (settings.hideFindInPanels || !foreground || waitingEpisode || addons.isEmpty() || request == handled) return@LaunchedEffect
        handled = request
        loading = true
        try {
            val media = result?.stremioMedia ?: existingMedia ?: run {
                val title = catalogTitle ?: return@LaunchedEffect
                resolveStremioMedia(title, item, addons.first(), artwork, apiKey, language) ?: run {
                    val failure = DiscoveryResult(message = "Couldn't match this title to Stremio.")
                    result = failure
                    cache.write(cacheKey, failure)
                    return@LaunchedEffect
                }
            }
            if (filterExplicit && hasExplicitCatalogContent(media)) return@LaunchedEffect
            val found = withTimeoutOrNull(25_000L) {
                store.allSources(media, token(media, episode), episode?.season, episode?.episode, log = log,
                    onProgress = { _, _, partial ->
                        if (partial.any(StreamResult::canPlayInApp)) publish(media, partial)
                    })
            }
            if (found != null) publish(media, found)
            else if (result == null) publish(media, emptyList())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (result?.streams.isNullOrEmpty()) {
                val failure = DiscoveryResult(message = "Couldn't load Stremio links.")
                result = failure
                cache.write(cacheKey, failure)
            }
        } finally { loading = false }
    }
    val streams by rememberLinkPresentation(
        identity = listOf(cacheKey, quality, settings.qualityFilter, settings.audioLanguage),
        input = result?.streams.orEmpty(),
        initial = result?.streams.orEmpty(),
    ) { orderDiscoverySources(it, quality, settings.qualityFilter, settings.audioLanguage) }
    return {
        StreamDiscoveryCard("Stremio · " + appStringResource(R.string.source_discovery_find_links), R.string.catalog_finding_stremio, item, artwork, streams, foreground && loading,
        result?.message ?: when {
            addons.isEmpty() -> appStringResource(R.string.app_text_no_add_ons_found)
            waitingEpisode -> appStringResource(R.string.app_text_select) + " · " + appStringResource(R.string.source_discovery_episode)
            else -> appStringResource(R.string.addons_returned_no_links)
        },
        icon = { stream -> addons.firstOrNull { it.streamOrigin == stream.addonOrigin }?.streamIcon() },
        requested = result != null,
        find = if (addons.isNotEmpty() && !waitingEpisode) ({ request++ }) else null,
        selection = selection,
    ) { picked, recoveryOrder ->
        val media = result?.stremioMedia ?: return@StreamDiscoveryCard
        val base = item.copy(imdbId = media.item.imdbId ?: item.imdbId, tmdbId = media.item.tmdbId ?: item.tmdbId,
            syncData = item.syncData - "catalogLinkPage" + mapOf("nuvoraDiscovery" to "stremio", "catalogSourcePanel" to "true", "stremioContentId" to media.id,
                "stremioContentType" to media.type, "stremioOrigin" to (picked.addonOrigin ?: media.owner.streamOrigin)))
        val target = episode?.let { episodeMediaItem(base, it) } ?: base
        suspend fun loadEpisode(ep: MediaEpisode, emit: (List<StreamResult>) -> Unit): List<StreamResult> {
            val key = cacheKeyFor(ep)
            val cached = cache.read(key)?.streams.orEmpty()
            if (cached.isNotEmpty()) {
                emit(cached)
                return cached
            }
            return store.allSources(media, token(media, ep), ep.season, ep.episode, workers = 2,
                onProgress = { _, _, links -> emit(links.filter(StreamResult::canPlayInApp)) })
                .filter(StreamResult::canPlayInApp).also {
                    if (it.isNotEmpty()) cache.write(key, DiscoveryResult(it, stremioMedia = media))
                }
        }
        play(PlaybackLaunch(target, picked, recoveryOrder, initialEpisode = episode,
            episodeProgressParentUrl = item.parentPlaybackUrl,
            skipFindingScreen = true, preferNextSourceOnStartup = true, episodeListComplete = false,
            refreshSources = { ep, expired ->
                val selected = ep ?: episode
                store.refreshSources(media, token(media, selected), selected?.season, selected?.episode, expired)
            },
            resolveEpisodeSources = if (episode != null) ({ ep -> loadEpisode(ep) {} }) else null,
            streamEpisodeSources = if (episode != null) ::loadEpisode else null,
        ))
        }
    }
}

internal data class DetailDiscovery(
    val nuvio: NuvioRepository,
    val runtime: NuvioRuntime,
    val addons: AddonRepository,
    val artwork: TmdbService,
    val settings: SettingsState,
    val quality: QualityPreference,
    val providers: List<ProviderRef>,
    val providerCatalog: ProviderCatalog,
    val scope: kotlinx.coroutines.CoroutineScope,
    val play: (PlaybackLaunch) -> Unit,
    val providerStore: ProviderRepository,
) {
    suspend fun providersForLinks(): DetailDiscovery {
        providerStore.restore()
        val installed = providerStore.registeredProviders()
            .sortedByDescending { providerStore.providerUsage(it.key) }
        return copy(providers = installed)
    }
}

internal fun MediaItem.discoveryTitle(): TmdbTitle = TmdbTitle(
    tmdbId ?: 0, if (kind == MediaKind.movie) "movie" else "tv", title,
    posterUrl, bannerUrl, year?.toString().orEmpty(), description.orEmpty(), imdbId,
)

@Composable
internal fun TmdbSourcePanels(
    discovery: DetailDiscovery,
    item: MediaItem,
    title: TmdbTitle = item.discoveryTitle(),
    existingMedia: AddonMedia? = null,
    initialSeason: Int? = null,
    initialEpisode: Int? = null,
    seasons: List<Int> = emptyList(),
    catalogEpisodes: (suspend (Int) -> List<MediaEpisode>)? = null,
    foreground: Boolean = true,
    resume: HistoryItem? = null,
) {
    if (discovery.settings.hideFindInPanels || item.kind == MediaKind.livestream) return
    val grouped = remember(item.episodes) { item.episodes.groupBy(MediaEpisode::season) }
    val availableSeasons = seasons.ifEmpty { grouped.keys.sorted() }
    val epis = item.kind != MediaKind.movie
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        val providerResume = resume?.takeIf { it.playbackDiscovery() == "cloudstream" && it.usesDiscoveryPanel() }
        val providerSelection = if (epis) rememberPanelEpisodes("cloudstream", item.url, availableSeasons,
            initialSeason, initialEpisode, grouped, catalogEpisodes, providerResume) else null
        ProviderLinkPanel(discovery, item, title, existingMedia, providerSelection, foreground, providerResume)
        val nuvioResume = resume?.takeIf { it.playbackDiscovery() == "nuvio" && it.usesDiscoveryPanel() }
        val stremioResume = resume?.takeIf { it.playbackDiscovery() == "stremio" && it.usesDiscoveryPanel() }
        val nuvioSelection = if (epis) rememberPanelEpisodes("nuvio", item.url, availableSeasons, initialSeason, initialEpisode, grouped, catalogEpisodes, nuvioResume) else null
        val nuvioCard = rememberNuvioDetailSources(title, item, nuvioSelection, discovery.nuvio, discovery.runtime,
            discovery.artwork, discovery.settings.nuvioTmdbKey, foreground, discovery.quality, discovery.settings, discovery.play, nuvioResume)
        nuvioCard()
        val stremioSelection = if (epis) rememberPanelEpisodes("stremio", item.url, availableSeasons, initialSeason, initialEpisode, grouped, catalogEpisodes, stremioResume) else null
        val stremioCard = rememberStremioDetailSources(item, stremioSelection, discovery.addons, discovery.artwork, foreground,
            title, existingMedia, discovery.settings.tmdbKey, discovery.settings.exploreLanguage, discovery.quality, discovery.settings, discovery.play, stremioResume)
        stremioCard()
    }
}

@Composable
private fun rememberPanelEpisodes(
    owner: String,
    itemKey: String,
    seasons: List<Int>,
    initialSeason: Int?,
    initialEpisode: Int?,
    grouped: Map<Int, List<MediaEpisode>>,
    load: (suspend (Int) -> List<MediaEpisode>)?,
    resume: HistoryItem? = null,
): DiscoveryEpisodes {
    val cache = LocalExploreDiscoveryCache.current
    var season by rememberSaveable(owner, itemKey, resume?.item?.url, initialSeason, initialEpisode) { mutableStateOf(resume?.let { it.season ?: it.item.playbackSeason } ?: cache.season(owner, itemKey)) }
    val selected = season?.takeIf { it in seasons } ?: initialSeason?.takeIf { it in seasons } ?: seasons.firstOrNull()
    val loaded by key(itemKey, selected) { produceState(emptyList<MediaEpisode>(), grouped) {
        value = grouped[selected].orEmpty()
        if (selected != null && value.isEmpty() && load != null) {
            try { value = load(selected) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { value = emptyList() }
        }
    } }
    val entries = grouped[selected] ?: loaded
    var token by rememberSaveable(owner, itemKey, selected, resume?.item?.url, initialSeason, initialEpisode) {
        mutableStateOf(selected?.takeIf { resume == null }?.let { cache.episode(owner, itemKey, it) })
    }
    val preferredSeason = resume?.season ?: resume?.item?.playbackSeason ?: initialSeason
    val preferredEpisode = resume?.episode ?: resume?.item?.playbackEpisode ?: initialEpisode
    val episode = entries.firstOrNull { it.url == token }
        ?: entries.firstOrNull { selected == preferredSeason && it.episode == preferredEpisode }
        ?: entries.firstOrNull()
    return DiscoveryEpisodes(seasons, selected, entries, episode, selectSeason = {
        cache.selectSeason(owner, itemKey, it)
        season = it
    }, selectEpisode = {
        cache.selectEpisode(owner, itemKey, it)
        token = it.url
    })
}
