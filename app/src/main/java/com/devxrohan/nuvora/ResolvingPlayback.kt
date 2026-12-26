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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.coroutineScope

internal class PendingPlayback(
    val item: MediaItem,
    val resolve: suspend () -> PlaybackLaunch?,
    val returnToDetail: ((PlaybackLaunch) -> Unit)?,
    val chooseSource: Boolean = false,
    val onCloseLinks: (() -> Unit)? = null,
    val catalogPage: CatalogLinkPage? = null,
) {
    var openedPlayer by mutableStateOf(false)
    var prepared by mutableStateOf<PlaybackLaunch?>(null)
    var candidates by mutableStateOf(emptyList<StreamResult>())
    var scanning by mutableStateOf(false)
    var provider by mutableStateOf<String?>(null)
    var resumeScan = false
    var loadedAt = 0L
    private var scanRoot: Job? = null

    fun scanContext(scope: CoroutineScope, forceRefresh: Boolean = false): ProviderScanSession {
        val root = scanRoot ?: SupervisorJob(scope.coroutineContext[Job]).also { scanRoot = it }
        return ProviderScanSession(CoroutineScope(scope.coroutineContext + root), forceRefresh)
    }

    fun stopScan() {
        scanRoot?.cancel()
        scanRoot = null
    }

    fun collectMore(launch: PlaybackLaunch, scope: CoroutineScope) {
        val progressive = launch.streamAdditionalSources
        val load = launch.additionalSources
        if (progressive == null && load == null) return
        scanning = true
        scanContext(scope).scope.launch {
            fun append(streams: List<StreamResult>) {
                candidates = (candidates + streams.filter(StreamResult::canPlayInApp)).distinctBy(StreamResult::sourceChoiceKey)
            }
            try {
                if (progressive != null) progressive(::append) else load?.invoke()?.let(::append)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the sources already found.
            } finally {
                scanning = false
            }
        }
    }
}

internal data class LinkPageKey(val title: String, val season: Int?, val episode: Int?, val episodeId: String? = null) {
    constructor(item: MediaItem) : this(item.parentPlaybackUrl, item.playbackSeason, item.playbackEpisode,
        item.url.takeIf { item.source == "stremio" && it != item.parentPlaybackUrl })
}

internal class LinkPageSession {
    private data class EntryKey(val links: LinkPageKey, val catalog: Boolean)
    private data class Page(
        val launch: PlaybackLaunch, val provider: String?, val savedAt: Long, val partial: Boolean,
    )
    private val pages = android.util.LruCache<EntryKey, Page>(12)
    private val played = android.util.LruCache<LinkPageKey, PlaybackLaunch>(8)

    fun rememberPlayback(launch: PlaybackLaunch) {
        if (!launch.preferNextSourceOnStartup || launch.stream.appLocalMedia) return
        val key = LinkPageKey(launch.item).copy(episodeId = null)
        played.put(key, launch.copy(
            startPaused = false, resumeOnPlay = false, resumeFraction = null,
            explicitResume = true, skipFindingScreen = true,
            additionalSources = null, streamAdditionalSources = null,
            autoLoadAdditionalSources = false, providerScan = null,
        ))
    }

    fun replay(key: LinkPageKey): PlaybackLaunch? = played.get(key.copy(episodeId = null))

    fun restore(key: LinkPageKey, request: PendingPlayback, resumePosition: Long?) {
        val catalog = request.catalogPage != null
        val page = cached(EntryKey(key, catalog)) ?: return
        request.prepared = page.launch.copy(startPositionMs = resumePosition, explicitResume = resumePosition != null)
        request.candidates = page.launch.candidates
        request.provider = page.provider
        request.loadedAt = page.savedAt
        // A saved catalog result remains usable even when the user left while other providers were running.
        request.resumeScan = page.partial && !catalog
    }

    private fun cached(key: EntryKey): Page? = pages.get(key)?.takeIf {
        val retention = if (key.catalog) 20 * 60_000L else 180_000L
        android.os.SystemClock.elapsedRealtime() - it.savedAt < retention
    }

    fun cachedSources(key: LinkPageKey): PlaybackLaunch? =
        (cached(EntryKey(key, true)) ?: cached(EntryKey(key, false)))?.launch

    fun save(key: LinkPageKey, request: PendingPlayback) {
        val prepared = request.prepared ?: return
        val links = request.candidates
        if (links.isEmpty()) return
        val saved = prepared.copy(candidates = links, additionalSources = null,
            streamAdditionalSources = null, autoLoadAdditionalSources = false)
        val catalog = request.catalogPage
        val savedAt = if (catalog == null) request.loadedAt else android.os.SystemClock.elapsedRealtime()
        pages.put(EntryKey(key, catalog != null), Page(saved, request.provider, savedAt,
            request.scanning || request.resumeScan))
    }
}

@Composable
internal fun ResolvingPlayback(request: PendingPlayback, artwork: TmdbService, scanScope: CoroutineScope,
    quality: QualityPreference, settings: SettingsState, providerIcon: (StreamResult) -> String?, close: () -> Unit, handingOff: Boolean = false,
    play: (PlaybackLaunch) -> Unit) {
    var failure by remember(request) { mutableStateOf(false) }
    var attempt by remember(request) { mutableIntStateOf(0) }
    var closing by remember(request) { mutableStateOf(false) }
    val owner = LocalContext.current.findActivity() as? androidx.lifecycle.LifecycleOwner
    LaunchedEffect(request, attempt, owner, closing) {
        if (closing) return@LaunchedEffect
        val page = request.catalogPage
        if (page != null) {
            if (request.scanning || request.prepared != null && !request.resumeScan) return@LaunchedEffect
            request.scanning = true
            request.resumeScan = false
            request.scanContext(scanScope, forceRefresh = attempt > 0).scope.launch {
                try {
                    val cached = request.candidates
                    page.sources(page.episode, refresh = attempt > 0).collect { batch ->
                        request.candidates = if (cached.isEmpty()) batch else
                            (cached + batch).distinctBy(StreamResult::sourceChoiceKey)
                        if (request.prepared == null && request.candidates.isNotEmpty()) {
                            request.prepared = page.launch(request.candidates.first(), request.candidates)
                            request.loadedAt = android.os.SystemClock.elapsedRealtime()
                        }
                        // Keep the first result immediate and coalesce follow-up updates.
                        delay(220)
                    }
                    failure = request.candidates.isEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DiscoveryLog().failure("Catalog", "Discovery", error)
                    failure = request.candidates.isEmpty()
                } finally {
                    request.scanning = false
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
                    request.loadedAt = android.os.SystemClock.elapsedRealtime()
                    request.resumeScan = false
                    request.collectMore(found, scanScope)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                request.stopScan()
                failure = true
            }
        }
        if (request.prepared != null && !request.resumeScan) return@LaunchedEffect
        if (request.chooseSource || owner == null) resolve()
        else owner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (!failure && request.prepared == null) resolve()
            awaitCancellation()
        }
    }
    val transition = remember(request) { androidx.compose.animation.core.Animatable(if (request.openedPlayer) 1f else 0f) }
    LaunchedEffect(request, closing) {
        if (!request.chooseSource) return@LaunchedEffect
        transition.animateTo(if (closing) 0f else 1f,
            androidx.compose.animation.core.tween(durationMillis = if (closing) 185 else 235))
        if (closing) close()
    }
    if (!request.chooseSource) BackHandler(onBack = close)
    val ready = request.prepared
    if (request.chooseSource) {
        fun refresh() {
            request.stopScan()
            request.prepared = null
            request.candidates = emptyList()
            request.provider = null
            request.resumeScan = false
            failure = false
            attempt++
        }
        val candidates = request.candidates
        val page = request.catalogPage
        val provider = request.provider
        val linkListState = androidx.compose.foundation.lazy.rememberLazyListState()
        val presentation by rememberLinkPresentation(
            identity = listOf(request, attempt, provider, quality, settings.qualityFilter, settings.audioLanguage),
            input = candidates,
            initial = Triple(emptyList<StreamResult>(), emptyList<LinkQualitySection>(), emptyList<StreamResult>()),
            deferWhileScrolling = linkListState,
        ) { links ->
            val ordered = orderDiscoverySources(links, quality, settings.qualityFilter, settings.audioLanguage)
            val visible = when {
                provider == null -> ordered
                page != null -> ordered.filter { it.catalogSource().name == provider }
                else -> ordered.filter { it.linkProviderKey() == provider }.ifEmpty { ordered }
            }
            val sections = groupDiscoveryLinks(visible, settings.audioLanguage.takeIf { page != null })
            val sources = (sections.flatMap(LinkQualitySection::streams) + ordered).distinctBy(StreamResult::sourceChoiceKey)
            val playback = if (page == null) sources else {
                val (preferred, other) = sources.partition { it.hasPreferredDiscoveryAudio(settings.audioLanguage) }
                preferred + other
            }
            Triple(ordered, sections, playback)
        }
        val (ranked, sections, recoveryOrder) = presentation
        val groups = remember(ranked, page) { if (page == null) ranked.groupBy(StreamResult::linkProviderKey) else emptyMap() }
        val selectedProvider = provider?.takeIf(groups::containsKey)
        val selectedSource = CatalogSource.entries.firstOrNull { it.name == provider }
        val catalogGroups = remember(ranked, page) {
            if (page != null) ranked.groupBy(StreamResult::catalogSource) else emptyMap()
        }
        val remote = usesTelevisionLayout()
        val backFocus = remember { FocusRequester() }
        Dialog(onDismissRequest = { if (!handingOff) closing = true },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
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
            BackHandler { if (!handingOff) closing = true }
            Box(Modifier.fillMaxSize()
                .focusGroup()
                .graphicsLayer {
                    alpha = transition.value
                    translationX = 18.dp.toPx() * (1f - transition.value)
                }
                .background(Color.Black).safeDrawingPadding()) {
                Column(Modifier.align(Alignment.Center).fillMaxHeight()
                    .then(if (remote) Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp)
                        else Modifier.widthIn(max = 760.dp).padding(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val item = ready?.item ?: request.item
                    if (!remote) PlayerIcon(R.drawable.ic_player_back, appStringResource(R.string.setup_previous),
                        modifier = Modifier.focusRequester(backFocus)) { closing = true }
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
                            if (remote) FilledIconButton(onClick = { closing = true },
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
                                        label = { ActionLabel(appStringResource(R.string.source_discovery_all_sources) + " (" + ranked.size + ")") },
                                        modifier = Modifier.tvFocusHighlight(FilterChipDefaults.shape, verticalInset = 8.dp))
                                }
                                items(CatalogSource.entries, key = { it.name }) { source ->
                                    val count = catalogGroups[source].orEmpty().size
                                    FilterChip(selectedSource == source, onClick = { request.provider = source.name },
                                        label = { ActionLabel(source.label + " (" + count + ")") },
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
                    if (failure && ready == null) {
                        Text(appStringResource(R.string.app_text_no_playable_link_found), color = Color.White)
                    }
                    if (page != null && !failure && selectedSource != null && sections.isEmpty() && ranked.isNotEmpty()) {
                        Text(appStringResource(R.string.app_text_no_playable_link_found), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).then(linkListEntrance(sections.isNotEmpty())),
                        state = linkListState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rankedLinkCards(sections, item, ready?.initialEpisode, artwork, providerIcon) { stream ->
                            if (ready == null || closing || handingOff) return@rankedLinkCards
                            request.openedPlayer = true
                            val launch = page?.launch(stream, recoveryOrder) ?: ready
                            play(launch.copy(stream = stream, candidates = recoveryOrder,
                                skipFindingScreen = true, preferNextSourceOnStartup = true, refreshSources = null,
                                additionalSources = null,
                                streamAdditionalSources = if (request.scanning) ({ emit ->
                                    snapshotFlow { request.candidates to request.scanning }.first { (links, running) ->
                                        emit(orderDiscoverySources(links, quality, settings.qualityFilter,
                                            settings.audioLanguage, audioFirst = page != null))
                                        !running
                                    }
                                }) else null,
                                autoLoadAdditionalSources = request.scanning))
                        }
                    }
                }
            }
        }
        return
    }
    PlaybackFindingScreen(request.item, artwork) {
        if (failure) {
            Text(appStringResource(R.string.app_text_no_playable_link_found), color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.setup_previous), color = Color.White) }
                Button(onClick = { failure = false; attempt++ }, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.setup_retry)) }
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
    OutlinedButton(onClick = skip, modifier = Modifier.focusRequester(skipFocus).tvFocusHighlight(verticalInset = 4.dp)) {
        ActionLabel(appStringResource(R.string.app_text_skip), color = Color.White)
    }
}

@Composable
internal fun PlaybackFindingProgress() {
    CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.dp)
    Text(appStringResource(R.string.app_text_finding_links), color = Color.White.copy(alpha = .82f))
}
