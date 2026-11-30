package com.devxrohan.nuvora

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.layout.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : com.lagradost.cloudstream3.MainActivity() {
    internal val playbackPip by lazy { PlaybackPip(this) }
    private val downloadRequests = MutableStateFlow(0L)
    private val appUpdateRequested = MutableStateFlow(false)
    private val appReopenCount = MutableStateFlow(0)
    private val extensionUpdateRequests = MutableStateFlow(0L)
    private var applicationReady = false
    private val engine by lazy { dev.devxrohan.cs3engine.android.ProviderEngine.get(this) }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        playbackPip.modeChanged(isInPictureInPictureMode)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        playbackPip.onUserLeave()
    }

    override fun onResume() {
        super.onResume()
        if (applicationReady) engine.attach(this)
    }

    override fun onPause() {
        if (applicationReady) engine.detach(this)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNotification(intent)
    }

    override fun onRestart() {
        super.onRestart()
        appReopenCount.value++
    }

    private fun handleNotification(intent: Intent) {
        when (intent.action) {
            DownloadNotifications.OPEN_DOWNLOADS -> downloadRequests.value = android.os.SystemClock.elapsedRealtimeNanos()
            UpdateNotifications.OPEN_APP_UPDATES -> appUpdateRequested.value = true
            UpdateNotifications.OPEN_EXTENSION_UPDATES -> extensionUpdateRequests.value = android.os.SystemClock.elapsedRealtimeNanos()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleNotification(intent)
        enableEdgeToEdge()
        try {
            startApplication()
            applicationReady = true
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            AppLogger.warn("Couldn't initialize the app", failure)
            setContent { NuvoraTheme { StartupErrorView(::recreate) } }
        }
    }

    private fun startApplication() {
        val repository = SettingsRepository(this)
        val addons = AddonRepository(this)
        val catalog = TmdbService(applicationContext, addons, television = isTelevision(this))
        val anime = AniListCatalog()
        val library = LibraryRepository(this)
        val history = HistoryRepository(this)
        val searchHistory = SearchHistory(this)
        val providers = ProviderRepository(this, engine)
        val downloads = DownloadRepository(this)
        val nuvio = NuvioRepository(this)
        val nuvioRuntime = NuvioRuntime(this)
        val tracking = TrackingAccounts(this)
        val subtitleSearch = SubtitleSearchService(this, addons)
        val updateNotifications = UpdateNotifications(this)
        setContent {
            val preferences by repository.settings.collectAsState()
            val notices = remember { AppNotices() }
            var pendingAppNotification by remember { mutableStateOf<GithubRelease?>(null) }
            var pendingExtensionNotification by remember { mutableStateOf(emptyList<String>()) }
            val updatePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) {
                    pendingAppNotification?.let(updateNotifications::appAvailable)
                    if (pendingExtensionNotification.isNotEmpty()) updateNotifications.extensionsUpdated(pendingExtensionNotification)
                }
                pendingAppNotification = null
                pendingExtensionNotification = emptyList()
            }
            fun requestUpdatePermission() {
                if (updateNotifications.permitPrompt()) updatePermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            fun notifyExtensionUpdates(names: List<String>) {
                if (!updateNotifications.extensionsUpdated(names)) {
                    pendingExtensionNotification = (pendingExtensionNotification + names).distinct()
                    requestUpdatePermission()
                }
            }
            LaunchedEffect(notices) { notices.display() }
            val deviceConfig = LocalConfiguration.current
            val appLocale = remember(preferences.language, deviceConfig) {
                val locales = deviceConfig.locales
                Locale.forLanguageTag(resolveAppLanguage(preferences.language, (0 until locales.size()).mapNotNull { locales[it] }))
            }
            val localizedConfig = remember(deviceConfig, appLocale) {
                Configuration(deviceConfig).apply { setLocales(LocaleList(appLocale)) }
            }
            val context = remember(localizedConfig) {
                ContextThemeWrapper(this, theme).apply { applyOverrideConfiguration(localizedConfig) }
            }
            val layoutDirection = if (TextUtils.getLayoutDirectionFromLocale(appLocale) == android.view.View.LAYOUT_DIRECTION_RTL)
                LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(
                LocalContext provides context,
                LocalAppResources provides context.resources,
                LocalAppNotices provides notices,
                LocalBrowseLayout provides preferences.browseLayout,
                LocalDetailSettings provides repository,
                LocalTvOverscan provides preferences.tvOverscanDp.dp,
                LocalCatalogTitlePlacement provides preferences.titlePosition,
                LocalConfiguration provides localizedConfig,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LaunchedEffect(providers) { providers.observeExtensionScreens() }
                val activityState by lifecycle.currentStateFlow.collectAsState()
                val resumed = activityState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                var checkedApp by remember { mutableStateOf(false) }
                var appUpdate by remember { mutableStateOf<GithubRelease?>(null) }
                val reopenCount by appReopenCount.collectAsState()
                var remindAt by remember { mutableIntStateOf(0) }
                var playbackActive by remember { mutableStateOf(false) }
                LaunchedEffect(preferences.setupComplete, preferences.notifyAppUpdates, resumed) {
                    if (!preferences.setupComplete || !preferences.notifyAppUpdates || !resumed || checkedApp) return@LaunchedEffect
                    val release = AppUpdates.checkAutomatically(context)
                    checkedApp = true
                    appUpdate = release
                    if (release != null && !updateNotifications.appAvailable(release)) {
                        pendingAppNotification = release
                        requestUpdatePermission()
                    }
                }
                val didCheck = remember(providers, nuvio, addons) { mutableSetOf<String>() }
                var updatedExtensions by remember { mutableStateOf(emptyList<String>()) }
                val checkUpdates = preferences.setupComplete && preferences.autoUpdateExtensions && resumed
                LaunchedEffect(providers, nuvio, addons, checkUpdates) {
                    if (!checkUpdates) return@LaunchedEffect
                    delay(5_000)
                    suspend fun check(category: String, refresh: suspend () -> List<String>) {
                        if (category in didCheck) return
                        snapshotFlow { playbackActive }.first { !it }
                        try { updatedExtensions = updatedExtensions + refresh(); didCheck.add(category) }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (failure: Exception) { AppLogger.warn("Couldn't update $category", failure) }
                    }
                    fun logFailure(message: String) { AppLogger.warn(message) }

                    check("provider extensions") {
                        providers.updateInstalled().also { it.failures.forEach(::logFailure) }.updated
                    }
                    check("Nuvio scrapers") {
                        nuvio.refreshAll(automatic = true, onFailure = ::logFailure).flatMap { report ->
                            report.updated.map(NuvioScraper::name) +
                                report.added.filter(NuvioScraper::android).map { "${report.repo.name}: ${it.name}" }
                        }
                    }
                    check("Stremio add-ons") { addons.refreshAll(onFailure = ::logFailure) }
                    if (updatedExtensions.isNotEmpty()) {
                        val names = updatedExtensions.distinct()
                        updatedExtensions = emptyList()
                        notices.show("${context.getString(R.string.update_extensions_title)}: ${names.joinToString()}")
                        notifyExtensionUpdates(names)
                    }
                }
                NuvoraTheme {
                    if (preferences.setupComplete) {
                        NuvoraApp(preferences, repository, catalog, anime, library, providers, history, addons, downloads,
                            nuvio, nuvioRuntime, tracking, searchHistory, subtitleSearch, playbackPip,
                            downloadRequests.collectAsState().value, extensionUpdateRequests.collectAsState().value,
                            ::notifyExtensionUpdates, { playbackActive = it })
                    } else {
                        FirstRunSetup(preferences, repository, providers, catalog) {
                            if (preferences.notifyAppUpdates) requestUpdatePermission()
                        }
                    }
                    val manuallyRequested by appUpdateRequested.collectAsState()
                    val available = appUpdate?.takeIf { preferences.notifyAppUpdates && reopenCount >= remindAt }
                    if (manuallyRequested || available != null && !playbackActive) {
                        AppUpdateDialog(AppUpdates.repository, knownRelease = appUpdate, remindLater = appUpdate != null) {
                            appUpdateRequested.value = false
                            remindAt = reopenCount + 1
                        }
                    }
                    CloudStreamWaitingOverlay(providers)
                    val manualPage by providers.manualExtensionPage.collectAsState()
                    manualPage?.let { page -> key(page) { ManualExtensionBrowser(page, providers::closeManualExtensionPage) } }
                }
            }
        }
    }
}

@Composable
private fun CloudStreamWaitingOverlay(store: ProviderRepository) {
    val waiting by store.extensionScreens.waiting.collectAsState()
    val request = waiting?.request ?: return
    val context = LocalContext.current
    key(request.id) {
        CloudStreamExtensionDialog(store, request) { error ->
            store.extensionScreens.dismiss(request.id)
            error?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
}

internal enum class Destination(val label: Int, val icon: Int? = null) {
    Home(R.string.nuvora_home, R.drawable.ic_nav_home),
    Search(R.string.nuvora_search, R.drawable.ic_nav_search),
    Explore(R.string.nuvora_explore, R.drawable.ic_nav_explore),
    Downloads(R.string.nuvora_download_destination, R.drawable.ic_action_download),
    Watchlist(R.string.nuvora_watchlist, R.drawable.ic_action_watchlist),
    Settings(R.string.nuvora_settings, R.drawable.ic_nav_settings_gear),
    CloudStream(R.string.nuvora_cloudstream_extensions),
    Stremio(R.string.nuvora_stremio_addons),
    Nuvio(R.string.nuvora_nuvio_plugins),
    Accounts(R.string.nuvora_accounts),
    Player(R.string.nuvora_player),
}

@Composable
internal fun DestinationIcon(destination: Destination, description: String? = null, tint: Color = LocalContentColor.current) {
    destination.icon?.let { Icon(painterResource(it), description, Modifier.size(24.dp), tint = tint) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NuvoraApp(settings: SettingsState, repository: SettingsRepository, catalog: TmdbService, anime: AniListCatalog, library: LibraryRepository, providers: ProviderRepository, history: HistoryRepository, addons: AddonRepository, downloads: DownloadRepository,
                       nuvio: NuvioRepository, nuvioRuntime: NuvioRuntime, tracking: TrackingAccounts, searchHistory: SearchHistory, subtitleSearch: SubtitleSearchService, pip: PlaybackPip, downloadRequest: Long, extensionUpdateRequest: Long,
                       notifyExtensionUpdates: (List<String>) -> Unit, setPlaybackActive: (Boolean) -> Unit) {
    val notices = LocalAppNotices.current
    var page by rememberSaveable { mutableStateOf(if (settings.startScreen == StartScreen.Library) Destination.Watchlist
        else Destination.valueOf(settings.startScreen.name)) }
    var libraryReturn by rememberSaveable { mutableStateOf(Destination.Home.name) }
    var libraryPushed by rememberSaveable { mutableStateOf(false) }
    fun openLibrary() {
        if (page != Destination.Downloads) {
            libraryReturn = page.name
            libraryPushed = true
        }
        page = Destination.Downloads
    }
    var selected by remember { mutableStateOf<TmdbTitle?>(null) }
    val trackerSessions by tracking.sessions.collectAsState()
    val traktRevision by tracking.traktSessionRevision.collectAsState()
    val canReadSync = Tracker.Trakt in trackerSessions && settings.recordHistory
    var pendingSyncedProgress by remember(tracking, canReadSync, traktRevision) { mutableStateOf<SyncProgressItem?>(null) }
    var openingSync by remember(tracking, canReadSync, traktRevision) { mutableStateOf<SyncProgressItem?>(null) }
    val detailSeasons = remember { mutableStateMapOf<String, Int>() }
    val detailBackStack = remember { mutableStateListOf<TmdbTitle>() }
    fun openCatalogDetails(title: TmdbTitle?) {
        detailBackStack.clear()
        pendingSyncedProgress = null
        selected = title
    }
    var addonTitle by remember { mutableStateOf<AddonMedia?>(null) }
    var providerTitle by remember { mutableStateOf<ProviderTitle?>(null) }
    var resumeEntry by remember { mutableStateOf<HistoryItem?>(null) }
    var checkingResume by remember { mutableStateOf<HistoryItem?>(null) }
    var nuvioTitle by remember { mutableStateOf<Pair<TmdbTitle, TmdbEpisodeSelection?>?>(null) }
    val installedProviders by providers.installed.collectAsState()
    val providerRefs = remember(installedProviders) { providers.registeredProviders() }
    val nuvioRepos by nuvio.repositories.collectAsState()
    val installedAddons by addons.installed.collectAsState()
    val providerCatalog = remember(providers) { providers.catalog() }
    val providerRecovery = rememberStartupRecovery(providers, StartupJob.Providers, enabled = selected != null) {
        providers.restore()
    }
    val downloadRecovery = rememberStartupRecovery(downloads, StartupJob.Downloads) {
        downloads.recover()
    }
    val bookmarks by library.items.collectAsState()
    val watching by history.items.collectAsState()
    var synced by remember(tracking, canReadSync, traktRevision) { mutableStateOf<List<SyncProgressItem>>(emptyList()) }
    var syncFailed by remember(tracking, canReadSync, traktRevision) { mutableStateOf(false) }
    var syncRevision by remember(tracking, canReadSync, traktRevision) { mutableIntStateOf(0) }
    var syncedRevision by remember(tracking, canReadSync, traktRevision) { mutableIntStateOf(-1) }
    var syncLoadedAt by remember(tracking, canReadSync, traktRevision) { mutableLongStateOf(0L) }
    LaunchedEffect(tracking, canReadSync, traktRevision, page == Destination.Home, syncRevision) {
        if (!canReadSync || page != Destination.Home) return@LaunchedEffect
        if (syncedRevision == syncRevision && android.os.SystemClock.elapsedRealtime() - syncLoadedAt < 300_000L) return@LaunchedEffect
        try {
            synced = tracking.playbackProgress()
            syncFailed = false
            syncedRevision = syncRevision
            syncLoadedAt = android.os.SystemClock.elapsedRealtime()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLogger.warn("Trakt playback progress could not be refreshed", failure)
            syncFailed = true
        }
    }
    val remoteShelf = remember(synced, watching) { synced.visibleSyncedProgress(watching) }
    val routeState = rememberSaveableStateHolder()
    var playing by remember { mutableStateOf<PlaybackLaunch?>(null) }
    var playbackReturnItem by remember { mutableStateOf<MediaItem?>(null) }
    var playbackReturnToDetail by remember { mutableStateOf<((PlaybackLaunch) -> Unit)?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checkingExtensionUpdates by remember { mutableStateOf(false) }
    fun checkExtensionUpdates() {
        if (checkingExtensionUpdates) return
        checkingExtensionUpdates = true
        scope.launch {
            try {
                val result = providers.updateInstalled(manual = true)
                val updated = result.updated.distinct()
                if (updated.isNotEmpty()) notifyExtensionUpdates(updated)
                val summary = when {
                    updated.isNotEmpty() -> "${context.getString(R.string.update_extensions_title)}: ${updated.joinToString()}"
                    providers.installed.value.isEmpty() -> context.getString(R.string.app_text_no_extensions_installed)
                    result.failures.isEmpty() -> context.getString(R.string.update_extensions_current)
                    else -> null
                }
                result.failures.forEach { AppLogger.warn(it) }
                val issue = result.failures.firstOrNull()?.let { context.getString(R.string.update_extension_check_failure, it) }
                notices.show(listOfNotNull(summary, issue).joinToString("\n"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppLogger.warn("Extension update check failed", failure)
                notices.show(context.getString(R.string.update_extension_check_failure, failure.message.orEmpty()))
            } finally {
                checkingExtensionUpdates = false
            }
        }
    }
    var pendingDownload by remember { mutableStateOf<Pair<MediaItem, StreamResult>?>(null) }
    var downloadSourceRequest by remember { mutableStateOf<DownloadSourceRequest?>(null) }
    var pendingPlayback by remember { mutableStateOf<PendingPlayback?>(null) }
    val enqueue: (MediaItem, StreamResult) -> Unit = { item, stream -> pendingDownload = item to stream }
    fun rememberPlayedSeason(launch: PlaybackLaunch, key: String) {
        (launch.initialEpisode?.season ?: launch.item.playbackSeason)?.let { detailSeasons[key] = it }
    }

    fun detailReturnAction(): ((PlaybackLaunch) -> Unit)? {
        val catalogDetail = selected ?: nuvioTitle?.first
        val providerDetail = providerTitle
        val addonDetail = addonTitle
        val key = addonDetail?.key ?: providerDetail?.key ?: catalogDetail?.key ?: return null
        val backStack = detailBackStack.toList()
        return { launch ->
            selected = catalogDetail
            providerTitle = providerDetail
            addonTitle = addonDetail
            nuvioTitle = null
            detailBackStack.clear()
            detailBackStack.addAll(backStack)
            rememberPlayedSeason(launch, key)
        }
    }

    fun launchPlayback(request: PlaybackLaunch) {
        if (playing != null) return
        val remote = pendingSyncedProgress?.takeIf { it.matchesEpisode(request.item) }
        pendingSyncedProgress = null
        val useRemote = remote != null && history.items.value.none {
            remote.matchesTitle(it.item) && it.timestamp >= remote.pausedAt
        }
        val launch = if (useRemote && remote != null) request.copy(resumeFraction = remote.fraction) else request
        fun playInApp() {
            playbackReturnToDetail = detailReturnAction()
            playing = launch
        }
        if (launch.resumeFraction != null || launch.stream.playbackLicense() != null) {
            playInApp()
            return
        }
        val playerId = repository.settings.value.preferredPlayerId
        if (playerId == null) {
            playInApp()
            return
        }
        val player = ExternalPlayer.fromId(playerId)
        val result = if (player == null) ExternalLaunchResult.AppUnavailable else openExternalPlayer(context, player, launch)
        val playerName = player?.label ?: playerId
        when (result) {
            ExternalLaunchResult.Opened -> {
                if (externalRequestHeaders(launch.stream.headers).isNotEmpty()) {
                    Toast.makeText(context, "$playerName may ignore request headers for this source.", Toast.LENGTH_SHORT).show()
                }
            }
            ExternalLaunchResult.AppUnavailable, ExternalLaunchResult.SourceUnavailable -> {
                val reason = if (result == ExternalLaunchResult.AppUnavailable) "$playerName is unavailable."
                    else "This source couldn't open in $playerName."
                Toast.makeText(context, "$reason Opening the built-in player.", Toast.LENGTH_SHORT).show()
                playInApp()
            }
        }
    }

    val metered = context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
    val preferredQuality = if (metered) settings.mobileQuality else settings.wifiQuality

    fun quickPlayFrom(item: MediaItem, returnToDetail: ((PlaybackLaunch) -> Unit)?, resolve: suspend () -> PlaybackLaunch?) {
        if (pendingPlayback == null && playing == null) pendingPlayback = PendingPlayback(item, resolve, returnToDetail)
    }

    fun quickPlay(item: MediaItem, resolve: suspend () -> PlaybackLaunch?) =
        quickPlayFrom(item, detailReturnAction(), resolve)

    fun resumeFromDetail(
        entry: HistoryItem,
        detailParent: String? = null,
        findFresh: (suspend () -> PlaybackLaunch?)? = null,
    ) {
        quickPlay(entry.item) {
            val launch = resolveHistoryPlayback(entry, providers, providerCatalog, addons, downloads, preferredQuality, settings.qualityFilter)
                ?: findFresh?.invoke()
            launch?.copy(
                startPositionMs = entry.position.coerceAtLeast(0L),
                explicitResume = true,
                episodeProgressParentUrl = detailParent ?: entry.detailParentUrl,
            )
        }
    }

    suspend fun playProviderTitle(title: ProviderTitle, loaded: ProviderTitleDetail?, downloadOnly: Boolean = false): PlaybackLaunch? {
        val detail = loaded ?: providerCatalog.details(title)
        val item = detail.item
        val episode = if (detail.movieData != null) null else item.firstPlayableEpisode()
        return resolveDirectPlayback(item, detail.movieData, episode, downloads, preferredQuality, settings.qualityFilter, downloadOnly,
            refreshSources = { token, _, _ -> providerCatalog.sources(title, token, refresh = true) },
        ) { token, _ ->
            providerCatalog.sources(title, token)
        }
    }

    suspend fun playTmdbTitle(title: TmdbTitle, selectedEpisode: TmdbEpisodeSelection? = null, downloadOnly: Boolean = false): PlaybackLaunch? {
        val offlineKey = selectedEpisode?.let { "${title.key}:S${it.season.number}E${it.episode.number}" } ?: title.key
        val offline = if (downloadOnly) null else downloads.entries().findForItem(offlineKey)
        val saved = offline?.offlineStream()
        if (offline != null && saved != null) return PlaybackLaunch(offline.item, saved)

        providers.restore()
        val launch = firstCatalogPlayback(title, providers.registeredProviders(), providerCatalog) { item, detail ->
            if (selectedEpisode == null) playProviderTitle(item, detail, downloadOnly)
            else {
                val match = detail.item.episodes.firstOrNull {
                    it.season == selectedEpisode.season.number && it.episode == selectedEpisode.episode.number && it.url.isNotBlank()
                }
                match?.let { episode ->
                    resolveDirectPlayback(detail.item, null, episode, downloads, preferredQuality, settings.qualityFilter, downloadOnly,
                        refreshSources = { token, _, _ -> providerCatalog.sources(item, token, refresh = true) },
                    ) { token, _ ->
                        providerCatalog.sources(item, token)
                    }
                }
            }
        } ?: resolveNuvioQuickPlay(title, nuvio, nuvioRuntime, catalog, settings, downloads, preferredQuality, selectedEpisode, downloadOnly)
        return launch?.copy(episodeProgressParentUrl = title.key)
    }

    val providerHero = HeroActions<ProviderTitle>(
        open = { providerTitle = it },
        play = { title ->
            quickPlayFrom(title.watchlistItem(), { launch ->
                providerTitle = title
                rememberPlayedSeason(launch, title.key)
            }) { playProviderTitle(title, null) }
        },
        isSaved = { title -> bookmarks.any { it.url == title.url } },
        toggleSaved = { title ->
            val saved = bookmarks.any { it.url == title.url }
            library.setBookmarked(title.watchlistItem(), !saved)
        },
    )
    val tmdbHero = HeroActions<TmdbTitle>(
        open = ::openCatalogDetails,
        play = { title ->
            quickPlayFrom(title.toMediaItem(), { launch ->
                openCatalogDetails(title)
                rememberPlayedSeason(launch, title.key)
            }) { playTmdbTitle(title) }
        },
        isSaved = { title -> bookmarks.any { it.url == title.key } },
        toggleSaved = { title -> library.setBookmarked(title.toMediaItem(), bookmarks.none { it.url == title.key }) },
    )
    val addonHero = HeroActions<AddonMedia>(
        open = { addonTitle = it },
        play = { title -> quickPlayFrom(title.item, { launch ->
            addonTitle = title
            rememberPlayedSeason(launch, title.key)
        }) {
            val (media, episodes) = addons.describe(title)
            val item = media.item.copy(episodes = episodes.map(AddonEpisode::toMediaEpisode))
            val episode = if (item.kind == MediaKind.movie) null else item.firstPlayableEpisode()
            resolveDirectPlayback(item, media.id, episode, downloads, preferredQuality, settings.qualityFilter,
                refreshSources = { token, ep, expired -> addons.refreshSources(media, token, ep?.season, ep?.episode, expired) },
            ) { token, ep ->
                addons.ownSources(media, token, ep?.season, ep?.episode)
                    .ifEmpty { addons.allSources(media, token, ep?.season, ep?.episode) }
            }
        } },
        isSaved = { title -> bookmarks.any { it.url == title.item.url } },
        toggleSaved = { title -> library.setBookmarked(title.item, bookmarks.none { it.url == title.item.url }) },
    )

    LaunchedEffect(openingSync, page, canReadSync) {
        val remote = openingSync ?: return@LaunchedEffect
        if (!canReadSync || page != Destination.Home) {
            openingSync = null
            return@LaunchedEffect
        }
        try {
            val target = catalog.syncedTitle(remote, settings.nuvioTmdbKey.ifBlank { settings.tmdbKey })
            if (target == null) {
                notices.show("No TMDB match for this Trakt title.")
                return@LaunchedEffect
            }
            if (settings.nuvioTmdbKey.isNotBlank() && nuvioRepos.sourceScrapers(target.kind).isNotEmpty()) {
                nuvioTitle = target to remote.selection()
            } else {
                openCatalogDetails(target)
            }
            pendingSyncedProgress = remote
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLogger.warn("Could not open a synced title", failure)
            notices.show("Could not open this Trakt title.")
        } finally {
            if (openingSync == remote) openingSync = null
        }
    }

    fun resumeHistory(entry: HistoryItem) {
        if (playing == null) checkingResume = entry
    }
    LaunchedEffect(checkingResume) {
        val entry = checkingResume ?: return@LaunchedEffect
        val metered = context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        val preference = if (metered) settings.mobileQuality else settings.wifiQuality
        val launch = resolveHistoryPlayback(entry, providers, providerCatalog, addons, downloads, preference, settings.qualityFilter)
        if (checkingResume != entry) return@LaunchedEffect
        checkingResume = null
        val parent = entry.parentItem()
        if (launch != null) {
            launchPlayback(launch)
            playbackReturnItem = parent.takeIf { playing != null }
            return@LaunchedEffect
        }
        if (entry.resumeEpisodeToken.isNullOrBlank()) {
            Toast.makeText(context, "No playback source found for this title", Toast.LENGTH_SHORT).show()
            return@LaunchedEffect
        }
        resumeEntry = null
        when (parent.source) {
            "cloudstream" -> scope.launch {
                try {
                    providers.restore()
                    val registered = providers.registeredProviders()
                    val provider = registered.firstOrNull { it.key == parent.syncData["providerKey"] }
                        ?: registered.firstOrNull { it.name == parent.provider }
                        ?: error("This provider is unavailable")
                    resumeEntry = entry
                    providerTitle = ProviderTitle(provider, parent.title, parent.url,
                        parent.posterUrl.takeIf(String::isNotBlank), parent.kind, parent.year)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Could not open saved episode", Toast.LENGTH_SHORT).show()
                }
            }
            "stremio" -> {
                val media = addons.bookmarkedMedia(parent)
                if (media == null) Toast.makeText(context, "This add-on is unavailable", Toast.LENGTH_SHORT).show()
                else {
                    resumeEntry = entry
                    addonTitle = media
                }
            }
            else -> {
                val seasonNumber = entry.season
                val episodeNumber = entry.episode
                val title = parent.toTmdbTitle()
                if (seasonNumber == null || episodeNumber == null || title == null) {
                    Toast.makeText(context, "Could not open saved episode", Toast.LENGTH_SHORT).show()
                    return@LaunchedEffect
                }
                val season = TmdbSeason(seasonNumber, "Season $seasonNumber")
                val episode = TmdbEpisode(episodeNumber, entry.episodeTitle ?: "Episode $episodeNumber",
                    null, entry.episodePosterUrl, null, null)
                nuvioTitle = title to TmdbEpisodeSelection(season, episode)
            }
        }
    }

    val openLocal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) { }
            val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?: "Local video"
            val item = MediaItem(name, uri.toString(), posterUrl = "")
            launchPlayback(PlaybackLaunch(item, StreamResult(item.url, "Local video", appLocalMedia = true)))
        }
    }
    LaunchedEffect(downloadRequest) {
        if (downloadRequest == 0L) return@LaunchedEffect
        checkingResume = null
        pendingPlayback = null
        playing = null
        playbackReturnItem = null
        playbackReturnToDetail = null
        openCatalogDetails(null)
        providerTitle = null
        addonTitle = null
        nuvioTitle = null
        pendingDownload = null
        downloadSourceRequest = null
        resumeEntry = null
        openLibrary()
    }
    LaunchedEffect(extensionUpdateRequest) {
        if (extensionUpdateRequest != 0L) page = Destination.Settings
    }
    fun openSaved(item: MediaItem) {
        when (item.source) {
            "stremio" -> {
                addonTitle = addons.bookmarkedMedia(item)
                if (addonTitle == null) android.widget.Toast.makeText(
                    context, "This add-on is unavailable", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            "cloudstream" -> scope.launch {
                try {
                    providers.restore()
                    val registered = providers.registeredProviders()
                    val provider = registered.firstOrNull { it.key == item.syncData["providerKey"] }
                        ?: registered.firstOrNull { it.name == item.provider }
                        ?: error("This provider is unavailable")
                    providerTitle = ProviderTitle(provider, item.title, item.url,
                        item.posterUrl.takeIf(String::isNotBlank), item.kind, item.year)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    android.widget.Toast.makeText(context, failure.message ?: "Couldn't open the watchlist title",
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            else -> openCatalogDetails(item.toTmdbTitle())
        }
    }
    var playbackInstance by remember { mutableIntStateOf(0) }
    val currentVideo = playing
    SideEffect { setPlaybackActive(currentVideo != null || pendingPlayback != null) }
    checkingResume?.let { entry ->
        LoadingDialog(
            title = entry.item.title,
            message = "Finding playback sources…",
            onCancel = { checkingResume = null },
        )
    }
    val owner = LocalContext.current.findActivity() as? androidx.lifecycle.LifecycleOwner
    val lifecycleState = owner?.lifecycle?.currentStateFlow?.collectAsState()?.value
    val inPip by pip.inPip.collectAsState()
    val started = lifecycleState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) != false
    val resumed = lifecycleState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) != false
    var pauseGrace by remember { mutableStateOf(true) }
    LaunchedEffect(started, resumed, inPip) {
        if (resumed || inPip) {
            pauseGrace = true
        } else {
            if (started) delay(400L)
            pauseGrace = false
        }
    }
    val visible = inPip || started && (resumed || pauseGrace)
    LaunchedEffect(tracking, visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            try { tracking.syncPending() } catch (_: java.io.IOException) { delay(30_000) }
        }
    }
    val television = usesTelevisionLayout()
    ActivityImmersiveMode(wantsImmersiveMode(currentVideo != null || pendingPlayback != null, television, settings.televisionFullscreen))
    val landscapeReady = PlaybackLandscapeReady(currentVideo != null || pendingPlayback != null, isTelevision(context))
    if (!landscapeReady && !inPip) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
        BackHandler {
            pendingPlayback = null
            playing = null
            playbackReturnItem = null
            playbackReturnToDetail = null
        }
        return
    }
    if (!started && !inPip && (currentVideo != null || pendingPlayback != null)) return
    pendingPlayback?.let { request ->
        ResolvingPlayback(request, catalog, close = { pendingPlayback = null }) { launch ->
            pendingPlayback = null
            if (resumeEntry != null) {
                playbackReturnItem = resumeEntry?.parentItem()
                resumeEntry = null
            }
            playbackReturnToDetail = request.returnToDetail
            playing = launch
        }
        return
    }
    if (currentVideo != null) {
        key(playbackInstance) {
            PlaybackScreen(currentVideo, history, catalog, settings, repository, subtitleSearch, pip, tracking.debrid,
                retain = { next ->
                    if (playing === currentVideo) {
                        playing = next
                        playbackInstance++
                    }
                },
                sync = { item, action, progress, session ->
                    if (action == "watched") scope.launch { tracking.anime.markWatched(item) }
                    scope.launch {
                        try {
                            tracking.trackPlayback(item, action, progress, session)
                        }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { }
                    }
                }) { lastItem, lastEpisode ->
                val finished = currentVideo.copy(item = lastItem, initialEpisode = lastEpisode)
                val returnToDetail = playbackReturnToDetail
                if (returnToDetail != null) returnToDetail(finished)
                else playbackReturnItem?.let { item ->
                    when (item.source) {
                        "cloudstream" -> {
                            val registered = providers.registeredProviders(includeStartupCache = true)
                            val provider = registered.firstOrNull { it.key == item.syncData["providerKey"] }
                                ?: registered.firstOrNull { it.name == item.provider }
                            if (provider != null) {
                                providerTitle = ProviderTitle(provider, item.title, item.url,
                                    item.posterUrl.takeIf(String::isNotBlank), item.kind, item.year).also { restored ->
                                        (lastEpisode?.season ?: lastItem.playbackSeason)?.let {
                                            detailSeasons[restored.key] = it
                                        }
                                    }
                            } else openCatalogDetails(item.toTmdbTitle())
                        }
                        "stremio" -> addonTitle = addons.bookmarkedMedia(item)?.also { restored ->
                            (lastEpisode?.season ?: lastItem.playbackSeason)?.let {
                                detailSeasons[restored.key] = it
                            }
                        }
                        else -> openCatalogDetails(item.toTmdbTitle())
                    }
                }
                playbackReturnItem = null
                playbackReturnToDetail = null
                playing = null
            }
        }
        return
    }
    val subpages = setOf(Destination.CloudStream, Destination.Stremio, Destination.Nuvio, Destination.Accounts, Destination.Player)
    val subpage = page in subpages
    val inLibrary = page == Destination.Downloads && libraryPushed
    val primary = Destination.entries.filterNot { it in subpages || television && it == Destination.Downloads }
    fun backFromChild() {
        page = if (inLibrary) Destination.valueOf(libraryReturn) else Destination.Settings
        libraryPushed = false
    }
    var searchFromHome by rememberSaveable { mutableStateOf(false) }
    var searchFocusRequest by remember { mutableIntStateOf(0) }
    var focusHomeSearchButton by remember { mutableStateOf(false) }
    val homeSearchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    fun returnToHomeFromSearch() {
        searchFromHome = false
        focusHomeSearchButton = true
        page = Destination.Home
    }
    BackHandler(subpage || inLibrary, onBack = ::backFromChild)
    BackHandler(page == Destination.Search && searchFromHome, onBack = ::returnToHomeFromSearch)
    BackHandler(page != Destination.Home && !subpage && !inLibrary && !(page == Destination.Search && searchFromHome)) {
        page = Destination.Home
    }
    val tvDetailsOpen = television &&
        (selected != null || providerTitle != null || addonTitle != null)
    BoxWithConstraints(Modifier.fillMaxSize().drawWithContent {
        if (tvDetailsOpen) drawRect(Color.Black) else drawContent()
    }.then(if (television) Modifier.padding(LocalTvOverscan.current) else Modifier)) {
        val wide = television || maxWidth >= tabletLayoutWidth
        val pick: (Destination) -> Unit = {
            if (television && it == Destination.Search) searchFocusRequest++
            libraryPushed = false
            searchFromHome = false
            focusHomeSearchButton = false
            page = it
        }
        val contentFocus = remember { FocusRequester() }
        val railFocus = remember { FocusRequester() }
        val bannerFocus = remember { FocusRequester() }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.exclude(WindowInsets.statusBars),
            snackbarHost = { AppNoticeOverlay(notices, wide) },
            bottomBar = {
                if (!wide && !inLibrary) CompactNavigation(primary, page, pick)
            },
        ) { insets ->
            Row(Modifier.fillMaxSize().padding(insets)) {
                if (wide && !inLibrary) {
                    val railSelection = if (subpage) Destination.Settings else page
                    if (television) {
                        AppSidebar(primary, railSelection, railFocus, enterContent = {
                            val bannerPage = page == Destination.Home || page == Destination.Explore
                            val enteredBanner = bannerPage && runCatching { bannerFocus.requestFocus() }.getOrDefault(false)
                            enteredBanner || contentFocus.requestFocus()
                        }, open = pick)
                    } else {
                        NavigationRail {
                            primary.forEach { destination ->
                                NavigationRailItem(railSelection == destination, { pick(destination) },
                                    icon = { DestinationIcon(destination) },
                                    label = { Text(appStringResource(destination.label)) })
                            }
                        }
                    }
                }
                val contentArea = if (television) {
                    Modifier.focusRequester(contentFocus)
                        .focusProperties {
                            onExit = {
                                if (!inLibrary && requestedFocusDirection == FocusDirection.Left && railFocus.requestFocus()) {
                                    cancelFocusChange()
                                }
                            }
                        }
                        .focusRestorer().focusGroup()
                        .padding(end = 18.dp, top = 12.dp, bottom = 8.dp)
                } else Modifier
                Column(Modifier.weight(1f).fillMaxHeight().then(contentArea)) {
                    StartupRecoveryBanner(StartupJob.Providers, providerRecovery)
                    StartupRecoveryBanner(StartupJob.Downloads, downloadRecovery)
                    val route = if (page == Destination.Search && searchFromHome) "provider-search" else page.name
                    val ownHeader = page in setOf(Destination.Home, Destination.Explore)
                    val showTitle = page !in setOf(Destination.Home, Destination.Explore, Destination.Search,
                        Destination.CloudStream, Destination.Stremio, Destination.Nuvio)
                    val inset = if (!ownHeader && !showTitle) Modifier.statusBarsPadding() else Modifier
                    CompositionLocalProvider(
                        LocalTelevisionBannerFocus provides bannerFocus.takeIf { television && ownHeader },
                        LocalTelevisionRailFocus provides railFocus.takeIf { television },
                    ) {
                        Column(Modifier.weight(1f).fillMaxWidth().pageEntrance(route).then(inset)) {
                            if (showTitle) TopAppBar(
                                title = { Text(appStringResource(page.label)) },
                                navigationIcon = {
                                    if (inLibrary) TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = ::backFromChild) { Text(appStringResource(R.string.setup_previous)) }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                            )
                            when (page) {
                                Destination.Home, Destination.Search -> routeState.SaveableStateProvider(route) {
                                    ProviderBrowseScreen(providers, providerCatalog, artwork = catalog, tmdbKey = settings.tmdbKey,
                                        search = page == Destination.Search,
                                        remote = television, searchHistory = searchHistory,
                                        foreground = selected == null && providerTitle == null && addonTitle == null && nuvioTitle == null,
                                        focusSearchOnEntry = page == Destination.Search && (searchFromHome || television),
                                        searchFocusRequest = searchFocusRequest,
                                        homeSearchOnly = searchFromHome,
                                        heroActions = providerHero,
                                        homeSearchAction = {
                                            HomeSearchAction(homeSearchFocus, focusHomeSearchButton, onFocused = {
                                                focusHomeSearchButton = false
                                            }) {
                                                searchFromHome = true
                                                page = Destination.Search
                                            }
                                        },
                                        watchHistory = if (settings.recordHistory) watching.take(30) else emptyList(),
                                        syncedProgress = remoteShelf, syncFailed = syncFailed,
                                        reloadSync = { syncRevision++ }, openSync = { openingSync = it },
                                        onResume = ::resumeHistory,
                                        onRemove = { history.remove(it.item.url) },
                                        onClearHistory = history::clearProgress,
                                        preferredLanguages = settings.providerLanguages,
                                        preferredMediaFilters = settings.setupMediaFilters,
                                        onWatchInfo = { openSaved(it.parentItem()) },
                                        openProviders = { pick(Destination.CloudStream) },
                                        openDownloads = ::openLibrary,
                                        addons = addons.takeIf { installedAddons.any { it.enabled } },
                                        nuvioKey = settings.nuvioTmdbKey.takeIf { key ->
                                            key.isNotBlank() && nuvioRepos.any { repo -> repo.scrapers.any { it.android && it.enabled } }
                                        },
                                        openAddon = {
                                            openCatalogDetails(null)
                                            providerTitle = null
                                            addonTitle = it
                                        },
                                        openNuvio = { title ->
                                            providerTitle = null
                                            addonTitle = null
                                            openCatalogDetails(title)
                                        },
                                    ) { title ->
                                        if (page == Destination.Search) {
                                            openCatalogDetails(null)
                                            addonTitle = null
                                        }
                                        providerTitle = title
                                    }
                                }
                                Destination.Explore -> routeState.SaveableStateProvider(page.name) {
                                    routeState.SaveableStateProvider(settings.exploreMode.name) {
                                        when (settings.exploreMode) {
                                            ExploreMode.movies -> ExploreScreen(settings, catalog, searchHistory,
                                                repository::setExploreLanguage, openSettings = { pick(Destination.Settings) },
                                                pickMode = repository::setExploreMode, heroActions = tmdbHero) { openCatalogDetails(it) }
                                            ExploreMode.anime -> AnimeExploreScreen(anime, catalog, settings, searchHistory,
                                                repository::setAnimeTitleLanguage, repository::setExploreMode, tmdbHero) { openCatalogDetails(it) }
                                            ExploreMode.stremio -> AddonExploreScreen(addons, catalog, searchHistory, settings.tmdbKey,
                                                pickMode = repository::setExploreMode, heroActions = addonHero) { addonTitle = it }
                                        }
                                    }
                                }
                                Destination.Downloads -> routeState.SaveableStateProvider(page.name) {
                                    DownloadsPanel(downloads) { item, stream -> launchPlayback(PlaybackLaunch(item, stream)) }
                                }
                                Destination.Watchlist -> routeState.SaveableStateProvider(page.name) {
                                    WatchlistScreen(bookmarks, catalog, settings.titlePosition == CatalogTitlePlacement.Inside,
                                        detailsVisible = selected != null || providerTitle != null || addonTitle != null,
                                        open = ::openSaved)
                                }
                                Destination.Settings, Destination.Player, Destination.Accounts, Destination.CloudStream,
                                Destination.Stremio, Destination.Nuvio -> routeState.SaveableStateProvider(page.name) {
                                    when (page) {
                                        Destination.CloudStream -> ProviderScreen(providers, catalog,
                                            checkingUpdates = checkingExtensionUpdates, checkUpdates = ::checkExtensionUpdates)
                                        Destination.Stremio -> AddonsScreen(addons, catalog, downloads, history, open = ::launchPlayback,
                                            download = enqueue, bookmarked = { item -> bookmarks.any { it.url == item.url } },
                                            bookmark = library::setBookmarked, debrid = tracking.debrid,
                                            requestPlayback = ::quickPlay, requestResume = { resumeFromDetail(it) }, preference = preferredQuality, filter = settings.qualityFilter)
                                        Destination.Nuvio -> NuvioSettings(nuvio, nuvioRuntime, settings, catalog, repository::setNuvioTmdbKey)
                                        else -> SettingsScreen(settings, repository, catalog, clearHistory = history::clear,
                                            openVideo = { openLocal.launch(arrayOf("video/*")) },
                                            openCloudStream = { pick(Destination.CloudStream) },
                                            openStremio = { pick(Destination.Stremio) },
                                            openNuvio = { pick(Destination.Nuvio) },
                                            openAccounts = { pick(Destination.Accounts) },
                                            openPlayer = { pick(Destination.Player) },
                                            page = when (page) {
                                                Destination.Player -> SettingsPage.Player
                                                Destination.Accounts -> SettingsPage.Accounts
                                                else -> SettingsPage.General
                                            },
                                            accountsContent = if (page == Destination.Accounts) accountSettingsContent(tracking) else ({}),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selected?.let { title -> routeState.SaveableStateProvider("detail:catalog:${title.key}") {
        TmdbDetailDialog(title, settings, catalog, anime, history,
            downloads = downloads,
            selectedSeason = detailSeasons[title.key],
            selectSeason = { detailSeasons[title.key] = it },
            bookmarked = bookmarks.any { it.url == title.key },
            bookmark = { details, value -> library.setBookmarked(details.toMediaItem(), value) },
            requestResume = { display, entry ->
                val episode = entry.catalogEpisodeSelection()
                resumeFromDetail(entry, display.key) {
                    if ((entry.episode != null || entry.item.playbackEpisode != null) && episode == null) null
                    else playTmdbTitle(display, episode)
                }
            },
            requestPlayback = { display, episode, logo ->
                quickPlay(display.toMediaItem().copy(logoUrl = logo)) { playTmdbTitle(display, episode) }
            },
            requestDownload = { display, episode ->
                val name = episode?.let { "${display.title} · S${it.season.number} E${it.episode.number}" } ?: display.title
                downloadSourceRequest = DownloadSourceRequest(name) { publish ->
                    playTmdbTitle(display, episode, downloadOnly = true)?.let { publish(it.item, it.candidates) }
                }
            },
            providers = providerRefs,
            providerCatalog = providerCatalog,
            openProvider = { providerTitle = it },
            foreground = providerTitle == null && addonTitle == null && nuvioTitle == null,
            openRecommendation = {
                detailBackStack.add(title)
                selected = it
            },
            play = { item, stream ->
                launchPlayback(PlaybackLaunch(item, stream))
            },
            close = {
                routeState.removeState("detail:catalog:${title.key}")
                selected = detailBackStack.removeLastOrNull()
                if (selected == null) pendingSyncedProgress = null
            },
        )
    } }
    providerTitle?.let { title -> routeState.SaveableStateProvider("detail:provider:${title.key}") {
        val metered = context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        val quality = if (metered) settings.mobileQuality else settings.wifiQuality
        ProviderDetailDialog(
            title, providerCatalog, catalog, downloads, history,
            tmdbKey = settings.tmdbKey, tmdbLanguage = settings.exploreLanguage,
            preferredSeason = detailSeasons[title.key],
            selectSeason = { detailSeasons[title.key] = it },
            close = {
                routeState.removeState("detail:provider:${title.key}")
                providerTitle = null
                resumeEntry = null
            },
            initialEpisodeToken = resumeEntry?.resumeEpisodeToken,
            preference = quality, filter = settings.qualityFilter, download = enqueue,
            requestPlayback = ::quickPlay, requestResume = { resumeFromDetail(it) }, bookmarked = bookmarks.any { it.url == title.url }, bookmark = library::setBookmarked) { launch ->
            resumeEntry = null
            launchPlayback(launch)
        }
    } }
    addonTitle?.let { title -> routeState.SaveableStateProvider("detail:addon:${title.key}") {
        AddonExploreDetails(
            title, addons, catalog, downloads, history,
            preferredSeason = detailSeasons[title.key],
            selectSeason = { detailSeasons[title.key] = it },
            close = {
                routeState.removeState("detail:addon:${title.key}")
                addonTitle = null
                resumeEntry = null
            },
            initialEpisodeToken = resumeEntry?.resumeEpisodeToken,
            requestPlayback = ::quickPlay, requestResume = { resumeFromDetail(it) }, preference = preferredQuality, filter = settings.qualityFilter,
            play = { launch ->
                resumeEntry = null
                launchPlayback(launch)
            }, download = enqueue, bookmarked = bookmarks.any { it.url == title.item.url },
            bookmark = library::setBookmarked)
    } }
    nuvioTitle?.let { (title, initialEpisode) ->
        NuvioSourcesDialog(title, nuvio, nuvioRuntime, catalog, settings, downloads, history,
            initialEpisode, close = { nuvioTitle = null; pendingSyncedProgress = null }, download = enqueue,
            requestResume = { entry ->
                resumeFromDetail(entry, title.key) {
                    resolveNuvioQuickPlay(title, nuvio, nuvioRuntime, catalog, settings, downloads, preferredQuality, entry.catalogEpisodeSelection())
                }
            }) { launch ->
            launchPlayback(launch)
            if (!television) nuvioTitle = null
        }
    }

    downloadSourceRequest?.let { request ->
        DownloadSourcePickerDialog(request, close = { downloadSourceRequest = null }) { item, stream ->
            downloadSourceRequest = null
            enqueue(item, stream)
        }
    }

    pendingDownload?.let { (item, stream) ->
        DownloadConfirmation(downloads, item, stream, close = { pendingDownload = null }, queued = {
            pendingDownload = null
            notices.show("Added to downloads")
        })
    }

}

@Composable
private fun CompactNavigation(destinations: List<Destination>, page: Destination, pick: (Destination) -> Unit) {
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val shape = RoundedCornerShape(32.dp)
    Box(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = maxOf(12.dp, inset - 8.dp)),
        contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 420.dp).fillMaxWidth().height(64.dp), shape = shape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)) {
            Row(Modifier.fillMaxSize()) {
                destinations.forEach { destination ->
                    val selected = destination == page
                    var focused by remember { mutableStateOf(false) }
                    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
                    val cell = RoundedCornerShape(26.dp)
                    val label = appStringResource(destination.label)
                    val color = MaterialTheme.colorScheme
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(cell)
                            .onFocusChanged { focused = it.isFocused }
                            .border(2.dp, if (focused && keyboard) color.onSurface else Color.Transparent, cell)
                            .selectable(selected, role = Role.Tab, onClick = { pick(destination) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        DestinationIcon(destination, label, if (selected) color.primary else color.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChoiceDialog(title: String, choices: List<Pair<String, String>>, selected: String, close: () -> Unit, pick: (String) -> Unit) {
    val remote = usesTelevisionLayout()
    val initial = choices.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = if (remote) initial else 0)
    val currentFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp), state = listState) {
            items(choices.size, key = { choices[it].first }) { index ->
                val (id, label) = choices[index]
                val focus = if (remote && index == initial) Modifier.focusRequester(currentFocus) else Modifier
                if (remote && index == initial) LaunchedEffect(currentFocus) { currentFocus.requestFocus() }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(focus).tvFocusHighlight(RoundedCornerShape(8.dp))
                    .selectable(id == selected, role = Role.RadioButton) { pick(id); close() },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = id == selected, onClick = null)
                    Spacer(Modifier.width(14.dp))
                    Text(label)
                }
            }
        }
    }, confirmButton = { TextButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = close) { Text(appStringResource(R.string.nuvora_cancel)) } },
        shape = RoundedCornerShape(24.dp))
}
