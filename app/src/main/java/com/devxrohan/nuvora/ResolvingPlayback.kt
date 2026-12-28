package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import dev.devxrohan.cs3engine.host.BrokerClock
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope

internal data class LinkPagePresentation(
    val ranked: List<StreamResult> = emptyList(),
    val sections: List<LinkQualitySection> = emptyList(),
    val recovery: List<StreamResult> = emptyList(),
    val catalogCounts: Map<CatalogSource, Int> = emptyMap(),
    val catalogSections: Map<CatalogSource, List<LinkQualitySection>> = emptyMap(),
    val providers: Map<String, List<StreamResult>> = emptyMap(),
)

internal class PendingPlayback(
    val item: MediaItem,
    val resolve: suspend () -> PlaybackLaunch?,
    val returnToDetail: ((PlaybackLaunch) -> Unit)?,
    val chooseSource: Boolean = false,
    val onCloseLinks: (() -> Unit)? = null,
    val catalogPage: CatalogLinkPage? = null,
    val autoSelectSource: Boolean = false,
    sourceLimit: Int = 100,
    val sourcePriority: CatalogSourcePriority = CatalogSourcePriority.Balanced,
) {
    val opensPlayerDirectly: Boolean get() = !chooseSource || autoSelectSource
    var openedPlayer by mutableStateOf(false)
    var prepared by mutableStateOf<PlaybackLaunch?>(null)
    var candidates by mutableStateOf(emptyList<StreamResult>())
    val hasCandidates by androidx.compose.runtime.derivedStateOf { candidates.isNotEmpty() }
    var scanning by mutableStateOf(false)
    var provider by mutableStateOf<String?>(null)
    var cachedPresentation: Pair<List<Any?>, LinkPagePresentation>? = null
    private var scanRoot: Job? = null
    private var collectingForPlayback = false
    var refreshCatalogSources = false
    val playbackSourceLimit = catalogSourceLimit(sourceLimit)

    fun beginPlayback() {
        openedPlayer = true
        collectingForPlayback = true
        if (candidates.size >= playbackSourceLimit) stopScan()
    }

    fun returnToLinks() { collectingForPlayback = false }

    fun acceptCandidates(streams: List<StreamResult>, deduplicated: Boolean = false) {
        val unique = if (deduplicated) streams else streams.distinctBy(StreamResult::sourceChoiceKey)
        candidates = if (collectingForPlayback && candidates.size < playbackSourceLimit) unique.take(playbackSourceLimit) else unique
        if (collectingForPlayback && candidates.size >= playbackSourceLimit) stopScan()
    }


    fun scanContext(scope: CoroutineScope, forceRefresh: Boolean = false): ProviderScanSession {
        val root = scanRoot ?: SupervisorJob(scope.coroutineContext[Job]).also { scanRoot = it }
        return ProviderScanSession(CoroutineScope(scope.coroutineContext + root), forceRefresh)
    }

    fun isCurrent(session: ProviderScanSession): Boolean =
        scanRoot?.isActive == true && session.scope.coroutineContext[Job] === scanRoot

    fun stopScan() {
        scanRoot?.cancel()
        scanRoot = null
        scanning = false
    }

    fun collectMore(launch: PlaybackLaunch, scope: CoroutineScope) {
        val progressive = launch.streamAdditionalSources
        val load = launch.additionalSources
        if (progressive == null && load == null) return
        scanning = true
        val session = scanContext(scope)
        session.scope.launch {
            fun append(streams: List<StreamResult>) {
                if (!isCurrent(session)) return
                acceptCandidates(candidates + streams.filter(StreamResult::canPlayInApp))
            }
            try {
                if (progressive != null) progressive(::append) else load?.invoke()?.let(::append)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the sources already found.
            } finally {
                if (isCurrent(session)) scanning = false
            }
        }
    }
}

internal data class LinkPageKey(val title: String, val season: Int?, val episode: Int?, val episodeId: String? = null) {
    constructor(item: MediaItem) : this(item.parentPlaybackUrl, item.playbackSeason, item.playbackEpisode,
        item.url.takeIf { item.source == "stremio" && it != item.parentPlaybackUrl }
            ?.removePrefix(item.parentPlaybackUrl + ":"))
}

internal class LinkPageSession {
    private data class EntryKey(val links: LinkPageKey, val catalog: Boolean)
    private data class Page(
        val launch: PlaybackLaunch, val provider: String?,
        val presentation: Pair<List<Any?>, LinkPagePresentation>?,
        val catalogPolicy: Pair<Int, CatalogSourcePriority>?,
    )
    private val pages = android.util.LruCache<EntryKey, Page>(12)
    private val played = android.util.LruCache<LinkPageKey, PlaybackLaunch>(8)

    fun rememberPlayback(launch: PlaybackLaunch, directCatalog: Boolean) {
        val provider = launch.item.source == "cloudstream" && launch.item.syncData["catalogSourcePanel"] != "true"
        if ((!provider && !directCatalog) || launch.stream.appLocalMedia || launch.catalogResumeHistory != null) return
        val key = LinkPageKey(launch.item)
        played.put(key, launch.copy(
            startPaused = false, resumeOnPlay = false, resumeFraction = null,
            explicitResume = true, skipFindingScreen = true,
            additionalSources = null, streamAdditionalSources = null,
            autoLoadAdditionalSources = false,
        ))
    }

    fun replay(key: LinkPageKey, position: Long?, catalog: Boolean, quality: QualityPreference): PlaybackLaunch? {
        val saved = played.get(key) ?: return null
        if ((saved.item.syncData["catalogLinkPage"] == "true") != catalog) return null
        if (catalog && saved.directCatalogQuality != quality) return null
        return saved.copy(startPositionMs = position ?: saved.startPositionMs)
    }

    fun restore(key: LinkPageKey, request: PendingPlayback, resumePosition: Long?) {
        val catalog = request.catalogPage != null
        val page = cached(EntryKey(key, catalog)) ?: return
        if (catalog && page.catalogPolicy != (request.playbackSourceLimit to request.sourcePriority)) {
            request.refreshCatalogSources = true
            return
        }
        request.prepared = page.launch.copy(startPositionMs = resumePosition, explicitResume = resumePosition != null)
        request.candidates = page.launch.candidates
        request.provider = page.provider
        request.cachedPresentation = page.presentation
    }

    private fun cached(key: EntryKey): Page? = pages.get(key)

    fun cachedSources(key: LinkPageKey): PlaybackLaunch? =
        (cached(EntryKey(key, true)) ?: cached(EntryKey(key, false)))?.launch

    fun save(key: LinkPageKey, request: PendingPlayback) {
        val prepared = request.prepared ?: return
        val links = request.candidates
        if (links.isEmpty()) return
        val saved = prepared.copy(candidates = links, additionalSources = null,
            streamAdditionalSources = null, autoLoadAdditionalSources = false, catalogResumeHistory = null)
        val catalog = request.catalogPage
        val page = Page(saved, request.provider, request.cachedPresentation,
            if (catalog == null) null else request.playbackSourceLimit to request.sourcePriority)
        pages.put(EntryKey(key, catalog != null), page)
        // A hero can open before the provider resolves the first episode or canonical title.
        val resolved = LinkPageKey(saved.item)
        if (resolved != key && catalog == null) pages.put(EntryKey(resolved, false), page)
    }
}

@Composable
internal fun ResolvingPlayback(request: PendingPlayback, artwork: TmdbService, scanScope: CoroutineScope,
    quality: QualityPreference, settings: SettingsState, catalogSources: List<CatalogSource>,
    providerIcon: (StreamResult) -> String?, close: () -> Unit, handingOff: Boolean = false,
    play: (PlaybackLaunch) -> Unit) {
    var failure by remember(request) { mutableStateOf(false) }
    var attempt by remember(request) { mutableIntStateOf(0) }
    var closing by remember(request) { mutableStateOf(false) }
    LaunchedEffect(request, handingOff) {
        if (!handingOff) request.returnToLinks()
    }
    val owner = LocalContext.current.findActivity() as? androidx.lifecycle.LifecycleOwner
    LaunchedEffect(request, attempt, owner, closing) {
        if (closing) return@LaunchedEffect
        if (request.autoSelectSource) {
            withFrameNanos { }
            withFrameNanos { }
        }
        val page = request.catalogPage
        if (page != null) {
            if (request.scanning || request.prepared != null) return@LaunchedEffect
            request.scanning = true
            val session = request.scanContext(scanScope, forceRefresh = attempt > 0)
            session.scope.launch {
                try {
                    val results = page.sources(page.episode, refresh = attempt > 0 || request.refreshCatalogSources)
                    results.collect { candidates ->
                        if (!request.isCurrent(session)) return@collect
                        if (request.prepared == null && candidates.isNotEmpty()) {
                            val launch = withContext(Dispatchers.Default) { page.launch(candidates.first(), candidates) }
                            if (!request.isCurrent(session)) return@collect
                            request.prepared = launch
                        }
                        request.acceptCandidates(candidates, deduplicated = true)
                    }
                    failure = request.candidates.isEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DiscoveryLog().failure("Catalog", "Discovery", error)
                    failure = request.candidates.isEmpty()
                } finally {
                    if (request.isCurrent(session)) request.scanning = false
                }
            }
            return@LaunchedEffect
        }
        suspend fun resolve() {
            try {
                val found = coroutineScope {
                    val work = async {
                        if (request.chooseSource) withContext(request.scanContext(scanScope, forceRefresh = attempt > 0)) { request.resolve() }
                        else request.resolve()
                    }
                    try {
                        if (request.chooseSource || BrokerClock.shared.await(work, 40_000)) work.await() else null
                    } finally {
                        work.cancel()
                    }
                }
                if (found == null) {
                    request.stopScan()
                    failure = true
                } else if (!request.chooseSource || found.stream.appLocalMedia) {
                    request.stopScan()
                    play(found)
                } else {
                    request.prepared = found
                    request.candidates = (request.candidates + found.candidates.ifEmpty { listOf(found.stream) })
                        .distinctBy(StreamResult::sourceChoiceKey)
                    request.collectMore(found, scanScope)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                request.stopScan()
                failure = true
            }
        }
        if (request.prepared != null) return@LaunchedEffect
        if (request.chooseSource || owner == null) resolve()
        else owner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (!failure && request.prepared == null) resolve()
            awaitCancellation()
        }
    }
    fun dismissPage() {
        if (handingOff || closing) return
        request.stopScan()
        request.onCloseLinks?.invoke()
        closing = true
    }
    val transition = remember(request) { androidx.compose.animation.core.Animatable(if (request.openedPlayer) 1f else 0f) }
    LaunchedEffect(request, closing) {
        if (!request.chooseSource) return@LaunchedEffect
        if (closing && request.onCloseLinks != null) withFrameNanos { }
        transition.animateTo(if (closing) 0f else 1f,
            androidx.compose.animation.core.tween(durationMillis = if (closing) 185 else 235))
        if (closing) close()
    }
    if (!request.chooseSource || request.autoSelectSource) BackHandler(onBack = close)
    val ready = request.prepared
    fun startSelectedSource(stream: StreamResult, recoveryOrder: List<StreamResult>, initial: List<StreamResult>? = null) {
        if (ready == null || closing || handingOff) return
        request.beginPlayback()
        val launch = request.catalogPage?.launch(stream, recoveryOrder) ?: ready
        val addonLinks = request.catalogPage == null
        val moreSources = addonLinks || request.scanning || request.candidates.size > recoveryOrder.size ||
            (initial != null && initial !== request.candidates)
        play(launch.copy(stream = stream, candidates = recoveryOrder,
            directCatalogQuality = quality.takeIf { request.autoSelectSource && request.catalogPage != null },
            addonLinkQuality = quality.takeIf { addonLinks },
            skipFindingScreen = true, preferNextSourceOnStartup = true, refreshSources = null,
            additionalSources = null,
            streamAdditionalSources = if (moreSources) ({ emit ->
                appendPlaybackLinks(request, recoveryOrder, quality, settings, !addonLinks && !request.autoSelectSource, emit)
            }) else null, autoLoadAdditionalSources = moreSources))
    }
    LaunchedEffect(request, ready, request.hasCandidates, request.scanning) {
        if (!request.autoSelectSource || request.openedPlayer || ready == null || handingOff || closing) return@LaunchedEffect
        val initial = snapshotFlow { request.candidates to !request.scanning }.firstCatalogPlaybackBatch(quality)
        val ordered = withContext(Dispatchers.Default) {
            orderDiscoverySources(initial.filter(StreamResult::canPlayInApp),
                quality, settings.qualityFilter, settings.audioLanguage)
        }.take(request.playbackSourceLimit)
        val first = ordered.firstOrNull()
        if (first != null) startSelectedSource(first, ordered, initial)
        else if (!request.scanning) failure = true
    }
    if (request.chooseSource && !request.autoSelectSource) {
        fun refresh() {
            request.stopScan()
            request.prepared = null
            request.candidates = emptyList()
            request.cachedPresentation = null
            request.provider = null
            failure = false
            attempt++
        }
        val page = request.catalogPage
        val provider = request.provider
        val linkListState = androidx.compose.foundation.lazy.rememberLazyListState()
        var navigationRevision by remember(request) { mutableStateOf(0) }
        var navigating by remember(request) { mutableStateOf(false) }
        LaunchedEffect(navigationRevision) {
            if (navigating) {
                delay(180)
                navigating = false
            }
        }
        LaunchedEffect(page, linkListState, handingOff) {
            val budget = page?.budget ?: return@LaunchedEffect
            try {
                snapshotFlow { !handingOff && (linkListState.isScrollInProgress || navigating) }.collect { budget.setScrolling(it) }
            } finally {
                budget.setScrolling(false)
            }
        }
        val icons = remember(request) { LinkProviderIcons() }
        val addonFilter = provider.takeIf { page == null }
        val presentationKey = listOf(addonFilter, quality, settings.qualityFilter, settings.audioLanguage)
        val presentation by rememberLinkPresentation(
            identity = listOf(request, attempt, presentationKey),
            input = emptyList<StreamResult>(),
            readInput = { request.candidates },
            navigationPaused = { navigating },
            initial = request.cachedPresentation?.takeIf { it.first == presentationKey }?.second ?: LinkPagePresentation(),
            deferWhileScrolling = linkListState,
            onPresentation = { request.cachedPresentation = presentationKey to it },
            stageInput = { previous, current ->
                val cached = request.cachedPresentation?.takeIf { it.first == presentationKey }?.second?.ranked
                nextPresentedLinks(previous ?: cached, current)
            },
        ) { links ->
            val ordered = orderDiscoverySources(links, quality, settings.qualityFilter, settings.audioLanguage)
            val visible = if (addonFilter == null) ordered
                else ordered.filter { it.linkProviderKey() == addonFilter }.ifEmpty { ordered }
            val sections = groupDiscoveryLinks(visible, settings.audioLanguage.takeIf { page != null })
            val sources = (sections.flatMap(LinkQualitySection::streams) + ordered).distinctBy(StreamResult::sourceChoiceKey)
            val playback = if (page == null) sources else {
                val (preferred, other) = sources.partition { it.hasPreferredDiscoveryAudio(settings.audioLanguage) }
                preferred + other
            }
            val perService = if (page == null) emptyMap() else buildMap<CatalogSource, MutableList<LinkQualitySection>> {
                for (section in sections) {
                    for ((source, streams) in section.streams.groupBy(StreamResult::catalogSource)) {
                        getOrPut(source) { mutableListOf() }.add(section.copy(streams = streams))
                    }
                }
            }
            val counts = perService.mapValues { (_, groups) -> groups.sumOf { it.streams.size } }
            val providers = if (page == null) ordered.groupBy(StreamResult::linkProviderKey) else emptyMap()
            prepareLinkCardRows(visible, ready?.item ?: request.item, ready?.initialEpisode)
            LinkPagePresentation(ordered, sections, playback, counts, perService, providers)
        }
        val (ranked, allSections, recoveryOrder) = presentation
        val groups = presentation.providers
        val selectedProvider = provider?.takeIf(groups::containsKey)
        val selectedSource = catalogSources.firstOrNull { it.name == provider }
        val sections = if (selectedSource == null) allSections else presentation.catalogSections[selectedSource].orEmpty()
        val catalogCounts = presentation.catalogCounts
        val remote = usesTelevisionLayout()
        val backFocus = remember { FocusRequester() }
        Dialog(onDismissRequest = { dismissPage() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            BrowsingDialogStatusBar()
            val view = LocalView.current
            SideEffect {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    window.setWindowAnimations(0)
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    window.setBackgroundDrawableResource(android.R.color.transparent)
                }
            }
            LaunchedEffect(remote, handingOff) {
                if (remote && !handingOff) {
                    withFrameNanos { }
                    runCatching { backFocus.requestFocus() }
                }
            }
            BackHandler { dismissPage() }
            Box(Modifier.fillMaxSize()
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                        navigating = true
                        navigationRevision++
                    }
                    false
                }
                .graphicsLayer {
                    alpha = transition.value
                    translationX = 18.dp.toPx() * (1f - transition.value)
                }
                .background(Color.Black).browsingSafeDrawingPadding()) {
                Column(Modifier.align(Alignment.Center).fillMaxHeight()
                    .then(if (remote) Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp)
                        else Modifier.widthIn(max = 760.dp).padding(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val item = ready?.item ?: request.item
                    if (!remote) PlayerIcon(R.drawable.ic_player_back, appStringResource(R.string.setup_previous),
                        modifier = Modifier.focusRequester(backFocus)) { dismissPage() }
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Box(Modifier.fillMaxWidth().height(if (remote) 220.dp else 136.dp)) {
                            TmdbArtwork(item.bannerUrl ?: item.posterUrl.takeIf(String::isNotBlank),
                                wide = true, catalog = artwork, modifier = Modifier.matchParentSize(), headers = item.headers)
                            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = .88f)),
                            )))
                            Text(item.title, Modifier.align(Alignment.BottomStart).padding(if (remote) 20.dp else 14.dp),
                                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = if (remote) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                            if (remote) FilledIconButton(onClick = ::dismissPage,
                                modifier = Modifier.align(Alignment.TopStart).padding(12.dp).size(56.dp)
                                    .focusRequester(backFocus).tvFocusHighlight(),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = .72f), contentColor = Color.White)) {
                                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_player_back),
                                    appStringResource(R.string.setup_previous), Modifier.size(30.dp))
                            }
                        }
                    }
                    val searching = request.scanning || ready == null && !failure
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val rotation = if (searching) {
                            androidx.compose.animation.core.rememberInfiniteTransition(label = "Source refresh")
                                .animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(
                                    androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)
                                ), label = "Source refresh rotation")
                        } else null
                        IconButton(onClick = ::refresh, enabled = !searching,
                            modifier = Modifier.size(44.dp).background(Color(0xFF26272A),
                                androidx.compose.foundation.shape.CircleShape).tvIconFocus()) {
                            Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_action_refresh),
                                appStringResource(R.string.setup_retry), Modifier.size(24.dp).graphicsLayer { rotationZ = rotation?.value ?: 0f },
                                tint = Color.White)
                        }
                        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (page != null) {
                                item {
                                    FilterChip(selectedSource == null, onClick = { request.provider = null },
                                        label = { ActionLabel(appStringResource(R.string.source_discovery_all_sources) +
                                            ranked.size.takeIf { it > 0 }?.let { " ($it)" }.orEmpty()) },
                                        modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                                items(catalogSources, key = { it.name }) { source ->
                                    val count = catalogCounts[source] ?: 0
                                    FilterChip(selectedSource == source, onClick = { request.provider = source.name },
                                        label = { ActionLabel(source.label + count.takeIf { it > 0 }?.let { " ($it)" }.orEmpty()) },
                                        modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                            } else {
                                item {
                                    FilterChip(selectedProvider == null, onClick = { request.provider = null },
                                        label = { ActionLabel(appStringResource(R.string.source_discovery_all_sources)) }, modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                                items(groups.keys.toList(), key = { it }) { key ->
                                    val first = groups.getValue(key).first()
                                    FilterChip(selectedProvider == key, onClick = { request.provider = key },
                                        label = { ActionLabel(first.providerName) },
                                        leadingIcon = { ProviderBadge(first.providerName, providerIcon(first), artwork, Modifier.size(21.dp)) },
                                        modifier = Modifier.tvFocusHighlight(androidx.compose.material3.FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                            }
                        }
                    }
                    if (request.scanning || ready == null && !failure) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val noLinks = !searching && (ranked.isNotEmpty() || !request.hasCandidates) && (ranked.isEmpty() ||
                        (selectedSource != null && catalogCounts[selectedSource] == null))
                    val fromAddOns = selectedSource in setOf(CatalogSource.Nuvio, CatalogSource.Stremio) ||
                        (page == null && (item.source == "stremio" || item.syncData["nuvoraDiscovery"] == "nuvio"))
                    if (noLinks) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        SourceEmptyMessage(appStringResource(if (fromAddOns) R.string.addons_returned_no_links
                            else R.string.no_links_found), color = Color.White)
                    } else LazyColumn(Modifier.fillMaxWidth().weight(1f).then(linkListEntrance(sections.isNotEmpty())),
                        state = linkListState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rankedLinkCards(sections, item, ready?.initialEpisode, artwork, providerIcon, icons) { stream ->
                            startSelectedSource(stream, recoveryOrder)
                        }
                    }
                }
            }
        }
        return
    }
    PlaybackFindingScreen(request.item, artwork) {
        if (failure) {
            SourceEmptyMessage(appStringResource(R.string.no_links_found), color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.setup_previous), color = Color.White) }
                Button(onClick = { failure = false; attempt++ }, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.setup_retry)) }
            }
        } else {
            PlaybackFindingProgress()
        }
    }
}

private suspend fun appendPlaybackLinks(
    request: PendingPlayback, initial: List<StreamResult>, quality: QualityPreference,
    settings: SettingsState, audioFirst: Boolean, emit: (List<StreamResult>) -> Unit,
) {
    val delivered = initial.mapTo(hashSetOf(), StreamResult::sourceChoiceKey)
    if (delivered.size >= request.playbackSourceLimit) return
    snapshotFlow { request.candidates to request.scanning }.conflate().first { (snapshot, scanning) ->
        val additions = withContext(Dispatchers.Default) {
            orderDiscoverySources(snapshot.filter { it.sourceChoiceKey() !in delivered },
                quality, settings.qualityFilter, settings.audioLanguage, audioFirst = audioFirst)
        }
        val batches = additions.take(request.playbackSourceLimit - delivered.size).chunked(6)
        for ((index, batch) in batches.withIndex()) {
            delivered.addAll(batch.map(StreamResult::sourceChoiceKey))
            emit(batch)
            if (index < batches.lastIndex) delay(100)
        }
        !scanning || delivered.size >= request.playbackSourceLimit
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
    OutlinedButton(onClick = skip, modifier = Modifier.focusRequester(skipFocus).tvFocusHighlight(verticalInset = 4.dp)) {
        ActionLabel(appStringResource(R.string.app_text_skip), color = Color.White)
    }
}

@Composable
internal fun PlaybackFindingProgress() {
    CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.dp)
    Text(appStringResource(R.string.app_text_finding_links), color = Color.White.copy(alpha = .82f))
}
