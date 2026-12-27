package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun NuvioSourcesDialog(
    title: TmdbTitle,
    store: NuvioRepository,
    runtime: NuvioRuntime,
    catalog: TmdbService,
    settings: SettingsState,
    downloads: DownloadRepository,
    history: HistoryRepository,
    initialEpisode: TmdbEpisodeSelection?,
    close: () -> Unit,
    download: (MediaItem, StreamResult) -> Unit,
    requestResume: (HistoryItem) -> Unit,
    play: (PlaybackLaunch) -> Unit,
) {
    val repos by store.repositories.collectAsState()
    val context = LocalContext.current
    val downloadEntries = rememberDownloadEntries(downloads)
    var seasons by remember { mutableStateOf<List<TmdbSeason>?>(null) }
    var savedSeason by rememberSaveable(title.key) { mutableStateOf(initialEpisode?.season?.number) }
    var season by remember { mutableStateOf(initialEpisode?.season) }
    var episode by remember { mutableStateOf(initialEpisode?.episode) }
    var pickSeason by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val tv = title.kind == "tv"
    val navigation = rememberTelevisionDetailFocus(usesTelevisionLayout())
    val (ascending, reverseOrder) = rememberEpisodeOrder()
    val language = settings.exploreLanguage
    val apiKey = settings.nuvioTmdbKey
    var mappingError by remember(title, apiKey, retry) { mutableStateOf<String?>(null) }
    val mappedTitle by produceState(title.takeIf { it.playbackTmdbId != null }, title, apiKey, retry) {
        value = try {
            catalog.resolveNuvioTitle(title, apiKey).also {
                if (it == null) mappingError = "No TMDB match was found for this title."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mappingError = "Couldn't look up this title on TMDB."
            null
        }
    }

    var episodes by remember(mappedTitle, season?.number, language, apiKey, retry) {
        mutableStateOf<List<TmdbEpisode>?>(null)
    }

    val browsingEpisodes = episode == null
    LaunchedEffect(mappedTitle, retry, browsingEpisodes, language, apiKey) {
        val resolvedTitle = mappedTitle ?: return@LaunchedEffect
        if (tv && browsingEpisodes && seasons == null) {
            try {
                seasons = catalog.seasons(resolvedTitle, apiKey, language)
                if (season == null) season = seasons?.firstOrNull { it.number == savedSeason }
                    ?: seasons?.firstOrNull { it.number > 0 } ?: seasons?.firstOrNull()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Couldn't load seasons"
            }
        }
    }
    LaunchedEffect(mappedTitle, season, retry, language, apiKey) {
        val resolvedTitle = mappedTitle ?: return@LaunchedEffect
        val current = season ?: return@LaunchedEffect
        episodes = null
        try {
            episodes = catalog.episodes(resolvedTitle, current.number, apiKey, language)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Couldn't load episodes"
        }
    }
    val plugins = remember(repos, mappedTitle?.kind ?: title.kind) {
        repos.sourceScrapers(mappedTitle?.kind ?: title.kind)
    }
    val discoveryCache = LocalExploreDiscoveryCache.current
    val scanKey = listOf("nuvio-detail", mappedTitle?.key ?: title.key, season?.number, episode?.number, apiKey, plugins)
    var scan by remember(scanKey, retry) {
        val cached = discoveryCache.read(scanKey)?.streams.orEmpty()
        mutableStateOf(cached.takeIf { it.isNotEmpty() }?.let {
            NuvioSourceProgress(plugins.size, finished = plugins.size, streams = it)
        })
    }
    var sourceQuery by remember(season?.number, episode) { mutableStateOf("") }
    var hdOnly by remember(season?.number, episode) { mutableStateOf(false) }
    LaunchedEffect(mappedTitle, scanKey, retry) {
        val resolvedTitle = mappedTitle ?: return@LaunchedEffect
        if (tv && episode == null) return@LaunchedEffect
        if (retry == 0 && scan?.streams?.isNotEmpty() == true) return@LaunchedEffect
        val requestedSeason = season?.number
        val requestedEpisode = episode?.number
        scanNuvioSources(plugins, onProgress = {
            if (it.streams.isNotEmpty() || scan?.streams.isNullOrEmpty() || !it.running) scan = it
        }) { (repo, scraper) ->
            runtime.sources(store.code(repo, scraper), scraper, resolvedTitle, requestedSeason, requestedEpisode,
                store.options(repo, scraper), apiKey)
        }.takeIf { it.isNotEmpty() }?.let { discoveryCache.write(scanKey, DiscoveryResult(streams = it)) }
    }

    val metered = context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
    val quality = if (metered) settings.mobileQuality else settings.wifiQuality
    val rows = scan?.streams.orEmpty()
    val ordered = remember(rows, quality, settings.qualityFilter, settings.audioLanguage) {
        orderDiscoverySources(rows, quality, settings.qualityFilter, settings.audioLanguage, audioFirst = true)
    }
    val visible = remember(ordered, sourceQuery, hdOnly) { ordered.filterSourceRows(sourceQuery, hdOnly) }

    val baseWithEpisodes = remember(title, mappedTitle, season, episodes) {
        val epModels = episodes.orEmpty().map { ep ->
            MediaEpisode(
                name = ep.name, url = "${season?.number ?: 1}:${ep.number}",
                season = season?.number ?: 1, episode = ep.number,
                description = ep.overview, posterUrl = ep.still, headers = emptyMap(),
                rating = null, runtime = ep.runtime, airDate = ep.airDate, airedAt = null,
                dubStatus = DubStatus.none, playbackPolicy = null, streams = emptyList(),
            )
        }
        (mappedTitle ?: title).toMediaItem().copy(episodes = epModels)
    }

    val recent by history.items.collectAsState()
    val resume = recent.resumeEntry(listOf(title.key, baseWithEpisodes.parentPlaybackUrl).distinct())
    val listState = rememberLazyListState()
    val saveEpisodeScroll = rememberEpisodeScrollRestore(listState, browsingEpisodes && !episodes.isNullOrEmpty())
    AlertDialog(onDismissRequest = close, title = {
        DetailHeadingActions {
            Column {
                Text(title.title)
                (mappedTitle?.year?.takeIf(String::isNotBlank) ?: title.year.takeIf(String::isNotBlank))?.let { year ->
                    Text(year, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }, text = {
        CompositionLocalProvider(LocalTelevisionDetailFocus provides navigation) {
        LazyColumn(Modifier.heightIn(max = 450.dp), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (resume != null) item(key = "resume") {
                DetailPlayButton(resume) { requestResume(resume) }
                if (!tv) DetailWatchProgress(resume)
            }
            (mappingError ?: error)?.let { message ->
                item {
                    Text(message, color = MaterialTheme.colorScheme.error)
                    DialogActionButton(onClick = { error = null; retry++ }) { ActionLabel(appStringResource(R.string.setup_retry)) }
                }
            }
            val resolvedTitle = mappedTitle
            if (resolvedTitle == null) {
                if (mappingError == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                return@LazyColumn
            }
            if (tv && episode == null) {
                if (seasons == null && error == null) item { AppLoadingIndicator() }
                if (seasons?.isEmpty() == true) item { Text(appStringResource(R.string.app_text_no_seasons_available)) }
                season?.let { current ->
                    item {
                        ActionFlow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DialogActionButton(onClick = { pickSeason = true }) { ActionLabel(current.name) }
                            DialogActionButton(onClick = reverseOrder) {
                                ActionLabel(appStringResource(if (ascending) R.string.ui_oldest_first else R.string.ui_newest_first))
                            }
                        }
                    }
                }
                if (episodes?.isEmpty() == true) item { Text(appStringResource(R.string.app_text_no_episodes_this_season)) }
                items(episodes.orEmpty().let { if (ascending) it else it.asReversed() }, key = TmdbEpisode::number) { row ->
                    val epUrl = "${title.toMediaItem().url}:S${season?.number}E${row.number}"
                    val entry = downloadEntries.findForItem(epUrl)
                    val offline = entry?.offlineStream()
                    DetailEpisodeRow(
                        "E${row.number} · ${row.name}", row.still, row.runtime, catalog,
                        play = {
                            savedSeason = season?.number
                            saveEpisodeScroll()
                            if (entry != null && offline != null) play(PlaybackLaunch(entry.item, offline))
                            else episode = row
                        },
                        watchHistory = history.detailEpisodeHistory(
                            listOf(baseWithEpisodes.parentPlaybackUrl), season?.number ?: 1, row.number,
                        ),
                        focusKey = "${season?.number}:${row.number}",
                    )
                }
            } else {
                val currentScan = scan
                if (currentScan == null || currentScan.running) item(key = "scan-progress") {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (currentScan == null) appStringResource(R.string.app_text_looking_for_sources) else
                        appStringResource(R.string.ui_label_6f0da174009f, currentScan.finished.toString(), currentScan.total.toString()),
                        style = MaterialTheme.typography.bodySmall)
                }
                currentScan?.emptyMessage()?.let { message ->
                    item(key = "scan-empty") {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            SourceEmptyMessage(localizedDiscoveryMessage(message))
                            if (currentScan.total > 0) DialogActionButton(onClick = { retry++ }) { ActionLabel(appStringResource(R.string.setup_retry)) }
                        }
                    }
                }
                if (ordered.isNotEmpty()) item(key = "source-filters") {
                    SourceSheetFilters(sourceQuery, { sourceQuery = it }, hdOnly, { hdOnly = !hdOnly })
                    if (visible.isEmpty()) SourceEmptyMessage(appStringResource(R.string.app_text_no_sources_match_these_filters))
                }

                val selected = episode
                val media = if (selected == null) baseWithEpisodes else baseWithEpisodes.copy(
                    title = "${baseWithEpisodes.title} · ${selected.name}",
                    url = "${baseWithEpisodes.url}:S${season?.number}E${selected.number}",
                    playbackSeason = season?.number, playbackEpisode = selected.number,
                    playbackParentUrl = baseWithEpisodes.url,
                    syncData = baseWithEpisodes.syncData + ("nuvoraDiscovery" to "nuvio"),
                )
                items(visible, key = { it.url + "\u0000" + it.headers.toSortedMap() }) { stream ->
                    SourceSheetRow(stream, play = {
                        play(PlaybackLaunch(media, stream, ordered, episodeListComplete = false,
                            preferNextSourceOnStartup = true, skipFindingScreen = true,
                            streamEpisodeSources = if (selected == null) null else ({ ep, emit ->
                                scanNuvioSources(plugins, onProgress = { emit(it.streams) }) { (repo, scraper) ->
                                    runtime.sources(store.code(repo, scraper), scraper, resolvedTitle, ep.season, ep.episode,
                                        store.options(repo, scraper), apiKey)
                                }
                            }),
                            refreshSources = refresh@{ ep, expired ->
                                val (repo, scraper) = plugins.singleOrNull { (_, entry) -> entry.name == expired.providerName }
                                    ?: return@refresh emptyList()
                                runtime.sources(store.code(repo, scraper), scraper, resolvedTitle,
                                    ep?.season ?: media.playbackSeason, ep?.episode ?: media.playbackEpisode,
                                    store.options(repo, scraper), apiKey)
                            },
                        ) { ep ->
                            scanNuvioSources(plugins) { (repo, scraper) ->
                                runtime.sources(store.code(repo, scraper), scraper, resolvedTitle, ep.season, ep.episode,
                                    store.options(repo, scraper), apiKey)
                            }
                        })
                    }, download = { download(media, stream) })
                }
                if (tv) item { DialogActionButton(onClick = { episode = null; error = null }) { ActionLabel(appStringResource(R.string.ui_episodes)) } }
            }
        }
        }
    }, confirmButton = { DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_close)) } })
    if (pickSeason) SeasonPicker(seasons.orEmpty(), season?.number, close = { pickSeason = false }) { season = it }

}
