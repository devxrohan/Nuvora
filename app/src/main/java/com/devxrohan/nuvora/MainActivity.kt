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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : com.lagradost.cloudstream3.MainActivity() {
    internal val playbackPip by lazy { PlaybackPip(this) }
    private val downloadRequests = MutableStateFlow(0L)
    private val appUpdateRequested = MutableStateFlow(false)
    private val appReopenCount = MutableStateFlow(0)
    private val extensionUpdateRequests = MutableStateFlow(0L)
    private val partyInvites = MutableStateFlow<String?>(null)
    private val releaseAlerts = MutableStateFlow<TmdbTitle?>(null)
    private val extensionInstallRequests = MutableStateFlow<ExtensionInstallLink?>(null)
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
            Intent.ACTION_VIEW -> {
                val partyCode = partyInviteCode(intent.dataString)
                if (partyCode != null) partyInvites.value = partyCode
                else parseExtensionInstallLink(intent.dataString)?.let { extensionInstallRequests.value = it }
            }
            ReleaseAlerts.OpenAction -> releaseAlerts.value = releaseNotificationTitle(intent)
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
        ReleaseAlerts(this).schedule()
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
            val maintenanceContext = LocalContext.current.applicationContext
            LaunchedEffect(maintenanceContext) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    pruneTemporarySubtitles(maintenanceContext)
                    LocalPlaybackRelay.cleanupLegacyCache(maintenanceContext)
                }
                AppUpdateInstaller.cleanupInstalledUpdates(maintenanceContext)
            }
            val notices = remember { AppNotices() }
            var pendingAppNotification by remember { mutableStateOf<GithubRelease?>(null) }
            var pendingExtensionNotification by remember { mutableStateOf(emptyList<String>()) }
            val notificationManager = remember { getSystemService(android.app.NotificationManager::class.java) }
            var notificationsEnabled by remember { mutableStateOf(notificationManager?.areNotificationsEnabled() == true) }
            DisposableEffect(Unit) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        notificationsEnabled = notificationManager?.areNotificationsEnabled() == true
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            val updatePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                notificationsEnabled = notificationManager?.areNotificationsEnabled() == true
                if (granted) {
                    pendingAppNotification?.let(updateNotifications::appAvailable)
                    if (pendingExtensionNotification.isNotEmpty()) updateNotifications.extensionsUpdated(pendingExtensionNotification)
                }
                pendingAppNotification = null
                pendingExtensionNotification = emptyList()
            }
            fun requestUpdatePermission(openSettingsIfAlreadyAsked: Boolean = false) {
                if (updateNotifications.permitPrompt()) {
                    updatePermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else if (openSettingsIfAlreadyAsked && !notificationsEnabled) {
                    runCatching {
                        startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                    }
                }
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
                LocalMobileFullscreen provides (preferences.setupComplete && preferences.mobileFullscreen &&
                    preferences.browseLayout != BrowseLayout.Television && !isTelevision(context, localizedConfig)),
                LocalDetailSettings provides repository,
                LocalTvOverscan provides preferences.tvOverscanDp.dp,
                LocalCatalogTitlePlacement provides preferences.titlePosition,
                LocalHomeCards provides preferences.homeCards,
                LocalShowCatalogQuality provides preferences.showCatalogQuality,
                LocalFilterExplicitContent provides preferences.filterExplicitContent,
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
                val updateNuvio by nuvio.autoUpdateEnabled.collectAsState()
                LaunchedEffect(providers, nuvio, addons, checkUpdates, updateNuvio, playbackActive) {
                    if (!checkUpdates || playbackActive) return@LaunchedEffect
                    delay(1_500)
                    suspend fun check(category: String, refresh: suspend () -> List<String>) {
                        if (category in didCheck) return
                        try { updatedExtensions = updatedExtensions + refresh(); didCheck.add(category) }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (failure: Exception) { AppLogger.warn("Couldn't update $category", failure) }
                    }
                    fun logFailure(message: String) { AppLogger.warn(message) }

                    kotlinx.coroutines.coroutineScope {
                        if (updateNuvio) launch {
                            check("Nuvio scrapers") {
                                nuvio.refreshAll(automatic = true, onFailure = ::logFailure).flatMap { report ->
                                    report.updated.map(NuvioScraper::name) +
                                        report.added.filter(NuvioScraper::android).map { "${report.repo.name}: ${it.name}" }
                                }
                            }
                        }
                        launch {
                            check("provider extensions") {
                                providers.updateInstalled().also { it.failures.forEach(::logFailure) }.updated
                            }
                        }
                        launch { check("Stremio add-ons") { addons.refreshAll(onFailure = ::logFailure) } }
                    }
                    if (updatedExtensions.isNotEmpty()) {
                        val names = updatedExtensions.distinct()
                        updatedExtensions = emptyList()
                        notices.show("${context.getString(R.string.update_extensions_title)}: ${names.joinToString()}")
                        notifyExtensionUpdates(names)
                    }
                }
                NuvoraTheme(preferences.colorTheme) {
                    if (preferences.setupComplete) {
                        val discoveryCache = remember { ExploreDiscoveryCache() }
                        CompositionLocalProvider(LocalExploreDiscoveryCache provides discoveryCache) {
                            NuvoraApp(preferences, repository, catalog, anime, library, providers, history, addons, downloads,
                                nuvio, nuvioRuntime, tracking, searchHistory, subtitleSearch, playbackPip,
                                downloadRequests.collectAsState().value, extensionUpdateRequests.collectAsState().value,
                                ::notifyExtensionUpdates, { playbackActive = it },
                                partyInvites.collectAsState().value, { partyInvites.value = null },
                                releaseAlerts.collectAsState().value, { releaseAlerts.value = null })
                        }
                    } else {
                        FirstRunSetup(preferences, repository, notificationsEnabled, accountPage = { close ->
                            NuvioAccountPage(
                                artwork = catalog, close = close, onboarding = true,
                                install = { address -> if (addons.installed.value.none { it.address == address }) addons.install(address) },
                                backup = { createCloudBackup(repository, providers, nuvio, addons) },
                                restore = { restoreCloudBackup(it, repository, providers, nuvio, addons) },
                                syncViewing = { account ->
                                    val current = repository.settings.value
                                    syncNuvioViewingData(applicationContext, account, library, history, catalog, current.tmdbKey, current.recordHistory, manual = true)
                                },
                            )
                        }) {
                            requestUpdatePermission(openSettingsIfAlreadyAsked = true)
                        }
                    }
                    val extensionInstall by extensionInstallRequests.collectAsState()
                    if (preferences.setupComplete && !playbackActive) extensionInstall?.let { request ->
                        ExtensionInstallDialog(request, providers, nuvio, addons, repository, notices) {
                            extensionInstallRequests.compareAndSet(request, null)
                        }
                    }
                    val manuallyRequested by appUpdateRequested.collectAsState()
                    val available = appUpdate?.takeIf { preferences.notifyAppUpdates && reopenCount >= remindAt }
                    if (extensionInstall == null && (manuallyRequested || available != null && !playbackActive)) {
                        AppUpdateDialog(AppUpdates.repository, knownRelease = appUpdate, remindLater = appUpdate != null) {
                            appUpdateRequested.value = false
                            remindAt = reopenCount + 1
                        }
                    }
                    CloudStreamWaitingOverlay(providers)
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
    NuvioAccount(R.string.nuvora_accounts),
    Player(R.string.nuvora_player),
    Misc(R.string.settings_misc),
    CatalogSettings(R.string.catalog_settings_title),
    Party(R.string.watch_party),
    HomeRows(R.string.customize_home_rows),
    AiStudio(R.string.nuvora_ai_studio),
    AiSettings(R.string.nuvora_ai_studio_settings),
}

@Composable
internal fun DestinationIcon(destination: Destination, description: String? = null, tint: Color = LocalContentColor.current,
    modifier: Modifier = Modifier.size(24.dp)) {
    destination.icon?.let { Icon(painterResource(it), description, modifier, tint = tint) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NuvoraApp(settings: SettingsState, repository: SettingsRepository, catalog: TmdbService, anime: AniListCatalog, library: LibraryRepository, providers: ProviderRepository, history: HistoryRepository, addons: AddonRepository, downloads: DownloadRepository,
                       nuvio: NuvioRepository, nuvioRuntime: NuvioRuntime, tracking: TrackingAccounts, searchHistory: SearchHistory, subtitleSearch: SubtitleSearchService, pip: PlaybackPip, downloadRequest: Long, extensionUpdateRequest: Long,
                       notifyExtensionUpdates: (List<String>) -> Unit, setPlaybackActive: (Boolean) -> Unit,
                       invite: String?, consumeInvite: () -> Unit, releaseAlert: TmdbTitle?, consumeRelease: () -> Unit) {
    val partyContext = LocalContext.current
    val partyRoom = remember(partyContext.applicationContext) { WatchPartyRoom(partyContext.applicationContext) }
    val studioStore = remember(partyContext.applicationContext) { AiStudioStore(partyContext.applicationContext) }
    val studio = remember(studioStore, catalog) { AiStudio(studioStore, catalog) }
    val studioShelves by studioStore.shelves.collectAsState()
    val studioSettings by studioStore.settings.collectAsState()
    val notices = LocalAppNotices.current
    var openTmdbKeyOnEntry by rememberSaveable { mutableStateOf(false) }
    val pickerPreview = BuildConfig.CATALOG_PREVIEW == "picker"
    var catalogHome by rememberSaveable { mutableStateOf(pickerPreview && repository.usesCatalogPreviewHome()) }
    val browseMode = if (settings.catalogOnlyHome) ExploreMode.movies else settings.exploreMode
    val homePage = if (settings.catalogOnlyHome || catalogHome) Destination.Explore else Destination.Home
    var sourcePickerOpen by remember { mutableStateOf(false) }
    var sourcePickerSession by remember { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableStateOf(if (settings.catalogOnlyHome || catalogHome) homePage else if (settings.startScreen == StartScreen.Library) Destination.Watchlist
        else Destination.valueOf(settings.startScreen.name)) }
    LaunchedEffect(settings.catalogOnlyHome) {
        if (settings.catalogOnlyHome && page == Destination.Home) page = Destination.Explore
        sourcePickerOpen = false
    }
    var selected by remember { mutableStateOf<TmdbTitle?>(null) }
    var studioShelfOnEntry by rememberSaveable { mutableStateOf<String?>(null) }
    var studioReturn by rememberSaveable { mutableStateOf(Destination.Watchlist) }
    var studioSettingsReturn by rememberSaveable { mutableStateOf(Destination.AiStudio) }
    val trackerSessions by tracking.sessions.collectAsState()
    val traktRevision by tracking.traktSessionRevision.collectAsState()
    val canReadSync = Tracker.Trakt in trackerSessions && settings.recordHistory
    var pendingSyncedProgress by remember(tracking, canReadSync, traktRevision) { mutableStateOf<SyncProgressItem?>(null) }
    var openingSync by remember(tracking, canReadSync, traktRevision) { mutableStateOf<SyncProgressItem?>(null) }
    val detailSeasons = remember { mutableStateMapOf<String, Int>() }
    val detailBackStack = remember { mutableStateListOf<TmdbTitle>() }
    var catalogNuvioOnly by rememberSaveable { mutableStateOf(false) }
    var catalogAllSources by rememberSaveable { mutableStateOf(true) }
    fun openCatalogDetails(title: TmdbTitle?, nuvioOnly: Boolean = false, showAllSources: Boolean = !nuvioOnly) {
        catalogNuvioOnly = nuvioOnly
        catalogAllSources = showAllSources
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
    KeepNuvioAccountSynced(repository, providers, nuvio, addons, library, history, catalog)
    val addonCatalogOptions = remember(installedAddons) {
        installedAddons.filter { it.hasHomeCatalog() }
            .distinctBy(InstalledAddon::streamOrigin).sortedBy(InstalledAddon::name)
    }
    val catalogOverride = addonCatalogOptions.firstOrNull {
        it.enabled && it.streamOrigin == settings.catalogHomeSource && it.streamOrigin !in settings.hiddenHomeCatalogs
    }
    val homeCatalogName = catalogOverride?.name ?: "TMDB"
    val providerCatalog = remember(providers) { providers.catalog() }
    val providerRecovery = rememberStartupRecovery(providers, StartupJob.Providers) {
        providers.restore()
    }
    val downloadRecovery = rememberStartupRecovery(downloads, StartupJob.Downloads) {
        downloads.recover()
    }
    val savedItems by library.items.collectAsState()
    val historyItems by history.items.collectAsState()
    val bookmarks = savedItems.visibleCatalogTitles()
    val watching = historyItems.visibleCatalogTitles()
    val studioLibrary = remember(watching, bookmarks) {
        StudioLibrary(watching.map(HistoryItem::parentItem), bookmarks)
    }
    val studioHomeRows = remember(studioShelves, studioSettings.daily) {
        studioShelves.filter { it.id != ForYouStudioShelf && it.pinned && (it.id != DailyStudioShelf || studioSettings.daily) }.associateBy(StudioShelf::homeKey)
    }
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
    val remoteShelf = remember(synced, watching) { synced.visibleSyncedProgress(watching) }.visibleCatalogTitles()
    val routeState = rememberSaveableStateHolder()
    var playing by remember { mutableStateOf<PlaybackLaunch?>(null) }
    LaunchedEffect(invite, playing == null) {
        if (invite != null && playing == null) {
            partyRoom.inviteCode = invite
            page = Destination.Party
            consumeInvite()
        }
    }
    LaunchedEffect(releaseAlert, playing == null) {
        if (releaseAlert != null && playing == null) {
            openCatalogDetails(releaseAlert)
            consumeRelease()
        }
    }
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
    val seasonDownloads = rememberSeasonDownload(downloads)
    var pendingPlayback by remember { mutableStateOf<PendingPlayback?>(null) }
    val enqueue: (MediaItem, StreamResult) -> Unit = { item, stream -> pendingDownload = item to stream }
    fun rememberPlayedSeason(launch: PlaybackLaunch, key: String) {
        (launch.initialEpisode?.season ?: launch.item.playbackSeason)?.let { detailSeasons[key] = it }
    }

    fun detailReturnAction(): ((PlaybackLaunch) -> Unit)? {
        val catalogDetail = selected ?: nuvioTitle?.first
        val isNuvioDetail = catalogNuvioOnly || nuvioTitle != null
        val allSources = catalogAllSources && nuvioTitle == null
        val providerDetail = providerTitle
        val addonDetail = addonTitle
        val key = addonDetail?.key ?: providerDetail?.key ?: catalogDetail?.key ?: return null
        val backStack = detailBackStack.toList()
        return { launch ->
            openCatalogDetails(catalogDetail, nuvioOnly = isNuvioDetail, showAllSources = allSources)
            providerTitle = providerDetail
            addonTitle = addonDetail
            nuvioTitle = null
            detailBackStack.clear()
            detailBackStack.addAll(backStack)
            rememberPlayedSeason(launch, key)
        }
    }

    val linkSessions = remember(settings.filterExplicitContent) { LinkPageSession() }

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
            launch.item.syncData["providerKey"]?.let(providers::recordProviderUse)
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
    val discoveryCache = LocalExploreDiscoveryCache.current
    val discoveryProviders = providerRefs.sortedByDescending { providers.providerUsage(it.key) }
    val detailDiscovery = DetailDiscovery(nuvio, nuvioRuntime, addons, catalog, settings,
        discoveryProviders, providerCatalog, scope, providers)
    var linkPageKey by remember { mutableStateOf<LinkPageKey?>(null) }

    fun replaySession(key: LinkPageKey, returnToDetail: ((PlaybackLaunch) -> Unit)?, position: Long?, catalog: Boolean): Boolean {
        val saved = linkSessions.replay(key, position, catalog, preferredQuality) ?: return false
        playbackReturnToDetail = returnToDetail
        playing = saved
        return true
    }

    fun quickPlayFrom(item: MediaItem, returnToDetail: ((PlaybackLaunch) -> Unit)?,
        chooseSource: Boolean = false, linkKey: LinkPageKey = LinkPageKey(item), resumePosition: Long? = null,
        onCloseLinks: (() -> Unit)? = null, catalogPage: CatalogLinkPage? = null,
        allowSessionReplay: Boolean = true,
        resolve: suspend () -> PlaybackLaunch?) {
        if (pendingPlayback == null && playing == null) {
            val directProvider = item.source == "cloudstream" &&
                item.syncData["catalogSourcePanel"] != "true" && item.syncData["catalogLinkPage"] != "true"
            val directCatalog = catalogPage != null && settings.hideCatalogLinkPage
            val resumeProvider = directProvider && !chooseSource && resumePosition != null
            if ((directCatalog || resumeProvider) && catalogPage?.resumeHistory == null &&
                replaySession(linkKey, returnToDetail, resumePosition, directCatalog)) return
            linkPageKey = linkKey.takeIf { chooseSource }
            pendingPlayback = PendingPlayback(item, resolve, returnToDetail, chooseSource, onCloseLinks, catalogPage,
                autoSelectSource = directCatalog,
                sourceLimit = if (catalogPage != null) settings.catalogSourceLimit else 150,
                sourcePriority = settings.catalogSourcePriority).also { request ->
                if (request.autoSelectSource) {
                    request.refreshCatalogSources = !allowSessionReplay
                } else if (chooseSource) linkSessions.restore(linkKey, request, resumePosition)
            }
        }
    }

    fun quickPlay(item: MediaItem, resolve: suspend () -> PlaybackLaunch?) =
        quickPlayFrom(item, detailReturnAction(), resolve = resolve)

    fun resumeFromDetail(
        entry: HistoryItem,
        detailParent: String? = null,
        chooseSource: Boolean = false,
        findFresh: (suspend () -> PlaybackLaunch?)? = null,
    ) {
        val key = if (entry.item.source == "stremio" && detailParent == null) LinkPageKey(entry.item)
        else LinkPageKey(detailParent ?: entry.parentItem().url,
            entry.season ?: entry.item.playbackSeason, entry.episode ?: entry.item.playbackEpisode)
        quickPlayFrom(entry.item, detailReturnAction(), chooseSource = chooseSource, linkKey = key,
            resumePosition = entry.position) {
            val launch = if (chooseSource) findFresh?.invoke()?.takeUnless { it.stream.appLocalMedia }
            else resolveHistoryPlayback(entry, providers, providerCatalog, addons, downloads, preferredQuality, settings.qualityFilter)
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

    suspend fun playTmdbTitle(title: TmdbTitle, selectedEpisode: TmdbEpisodeSelection? = null,
        downloadOnly: Boolean = false, nuvioOnly: Boolean = false, allowOffline: Boolean = true,
        onDownloadSources: ((MediaItem, List<StreamResult>) -> Unit)? = null): PlaybackLaunch? {
        val offlineKey = selectedEpisode?.let { "${title.key}:S${it.season.number}E${it.episode.number}" } ?: title.key
        val offline = if (downloadOnly || !allowOffline) null else downloads.entries().findForItem(offlineKey)
        val saved = offline?.offlineStream()
        if (offline != null && saved != null) return PlaybackLaunch(offline.item, saved)

        if (nuvioOnly) return resolveNuvioQuickPlay(title, nuvio, nuvioRuntime, catalog, settings,
            downloads, preferredQuality, selectedEpisode, downloadOnly, allowOffline, onDownloadSources)?.copy(episodeProgressParentUrl = title.key)

        providers.restore()
        val launch = firstCatalogPlayback(title, providers.registeredProviders(), providerCatalog,
            settings.filterExplicitContent) { item, detail ->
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
        }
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
        open = { openCatalogDetails(it) },
        play = { title ->
            val showDetail: (PlaybackLaunch) -> Unit = { launch ->
                openCatalogDetails(title)
                rememberPlayedSeason(launch, title.key)
            }
            quickPlayFrom(title.toMediaItem(), showDetail) { playTmdbTitle(title) }
        },
        isSaved = { title -> bookmarks.any { it.url == title.key } },
        toggleSaved = { title -> library.setBookmarked(title.toMediaItem(), bookmarks.none { it.url == title.key }) },
    )
    val nuvioHero = tmdbHero.copy(
        open = { openCatalogDetails(it, nuvioOnly = true) },
        toggleSaved = { title ->
            val item = title.toMediaItem()
            library.setBookmarked(item.copy(syncData = item.syncData + ("nuvoraDiscovery" to "nuvio")),
                bookmarks.none { it.url == title.key })
        },
        play = { title ->
            quickPlayFrom(title.toMediaItem(), { launch ->
                openCatalogDetails(title, nuvioOnly = true)
                rememberPlayedSeason(launch, title.key)
            }, chooseSource = true) { playTmdbTitle(title, nuvioOnly = true) }
        },
    )
    suspend fun playAddonTitle(title: AddonMedia, resume: HistoryItem? = null): PlaybackLaunch? {
        val (media, episodes) = addons.describe(title)
        val catalogItem = media.item.let { if (title.item.isHomeCatalogTitle) it.asHomeCatalogTitle() else it }
        val item = catalogItem.copy(episodes = episodes.map(AddonEpisode::toMediaEpisode))
        val episode = when {
            item.kind == MediaKind.movie || item.kind == MediaKind.livestream -> null
            episodes.isEmpty() && addons.canPlayTitleWithoutEpisodes(media) -> null
            resume != null -> resume.resumeEpisode(item.episodes) ?: resume.catalogEpisodeSelection()?.let { selected ->
                val episode = catalogSourceEpisode(selected.season, selected.episode)
                val originalToken = resume.resumeEpisodeToken?.takeIf { it.startsWith("${media.id}:") }
                episode.copy(url = originalToken ?: "${media.id}:${episode.season}:${episode.episode}")
            } ?: return null
            else -> item.firstPlayableEpisode()
        }
        val initialToken = episode?.url ?: media.id
        val completed = mutableSetOf<String>()
        var continuous: ContinuousProviderScan? = null
        val launch = resolveDirectPlayback(item, media.id, episode, downloads, preferredQuality, settings.qualityFilter,
            chooseSource = true, allowOffline = resume == null, audioLanguage = settings.audioLanguage,
            refreshSources = { token, ep, expired -> addons.refreshSources(media, token, ep?.season, ep?.episode, expired) },
        ) { token, ep ->
            if (token != initialToken) addons.allSources(media, token, ep?.season, ep?.episode)
            else {
                val run = startProviderScan { emit ->
                    addons.allSources(media, token, ep?.season, ep?.episode,
                        onProgress = { _, _, streams -> emit(streams) })
                }
                continuous = run
                run?.first() ?: addons.firstSources(media, token, ep?.season, ep?.episode, completed)
            }
        }
        if (launch == null || launch.stream.appLocalMedia) return launch
        val episodic = launch.copy(streamEpisodeSources = if (episode == null) null
            else ({ next, emit -> addons.episodeSources(media, next, emit) }))
        return if (continuous != null) episodic.copy(autoLoadAdditionalSources = true, streamAdditionalSources = continuous?.let { it::updates })
        else episodic.copy(
            streamAdditionalSources = { emit ->
                addons.allSources(media, initialToken, episode?.season, episode?.episode,
                    excludedOrigins = completed, onProgress = { _, _, streams -> emit(streams) })
            },
            autoLoadAdditionalSources = true,
        )
    }
    suspend fun partyCatalogMedia(display: TmdbTitle): AddonMedia? {
        val imdb = display.imdbId
        if (installedAddons.none { it.enabled && it.hasResource("stream") }) return null
        return addons.mediaFromImdb(display.toMediaItem()) ?: addons.search(display.title, honorMainCatalog = false).firstOrNull { candidate ->
            if (imdb != null) candidate.item.imdbId == imdb || candidate.id == imdb
            else candidate.item.tmdbId == display.id
        }
    }

    suspend fun playFromPartyCatalog(display: TmdbTitle, season: Int?, episode: Int?): PlaybackLaunch? {
        val match = partyCatalogMedia(display) ?: return null
        val resume = if (episode != null && season != null) HistoryItem(match.item, 0L, 0L, season = season, episode = episode) else null
        return playAddonTitle(match, resume)
    }

    fun catalogDownloadPage(display: TmdbTitle, episode: TmdbEpisodeSelection?): CatalogLinkPage =
        CatalogLinkPage(detailDiscovery, discoveryCache, display, display.toMediaItem(),
            episode?.let { catalogSourceEpisode(it.season, it.episode) })

    suspend fun queueCatalogEpisode(display: TmdbTitle, episode: TmdbEpisodeSelection, preferNuvio: Boolean): Boolean {
        if (preferNuvio) return downloads.enqueueFromUpdates { publish ->
            playTmdbTitle(display, episode, downloadOnly = true, nuvioOnly = true, onDownloadSources = publish)
                ?.let { publish(it.item, it.candidates) }
        }
        val page = catalogDownloadPage(display, episode)
        return downloads.enqueueCatalogSources(page, preferredQuality, settings.qualityFilter, settings.audioLanguage)
    }

    suspend fun smartDownloadNext(item: MediaItem, current: MediaEpisode?): Boolean {
        val parent = HistoryItem(item, 0, 0, episodeTitle = current?.name).parentItem()
        val season = current?.season ?: item.playbackSeason
        val number = current?.episode ?: item.playbackEpisode
        val token = current?.url
        return when {
            parent.source == "cloudstream" -> {
                providers.restore()
                val refs = providers.registeredProviders()
                val provider = refs.firstOrNull { it.key == parent.syncData["providerKey"] }
                    ?: refs.firstOrNull { it.name == parent.provider } ?: return false
                val title = ProviderTitle(provider, parent.title, parent.url, parent.posterUrl,
                    parent.kind, parent.year, parent.syncData["providerContentType"], parent.headers)
                val details = providerCatalog.details(title).item
                val active = current ?: currentEpisodeOf(item.copy(episodes = details.episodes))
                val next = nextEpisodeFor(details, active) ?: return false
                downloads.enqueueBest(episodeMediaItem(details, next),
                    orderDownloadSources(providerCatalog.sources(title, next.url), preferredQuality, settings.qualityFilter, settings.audioLanguage))
            }
            parent.source == "stremio" || parent.syncData["nuvoraDiscovery"] == "stremio" -> {
                val entry = addons.bookmarkedMedia(parent) ?: addons.savedDiscoveryMedia(parent) ?: addons.mediaFromImdb(parent)
                    ?: partyCatalogMedia(parent.discoveryTitle()) ?: return false
                val (media, videos) = addons.describe(entry)
                val model = media.item.copy(episodes = videos.map(AddonEpisode::toMediaEpisode))
                val active = model.episodes.firstOrNull { token != null && it.url == token }
                    ?: model.episodes.firstOrNull { it.season == season && it.episode == number } ?: return false
                val next = nextEpisodeFor(model, active) ?: return false
                downloads.enqueueBest(episodeMediaItem(model, next),
                    orderDownloadSources(addons.allSources(media, next.url, next.season, next.episode), preferredQuality, settings.qualityFilter, settings.audioLanguage))
            }
            else -> {
                if (season == null || number == null) return false
                val original = parent.toTmdbTitle() ?: parent.discoveryTitle()
                val preferNuvio = parent.syncData["nuvoraDiscovery"] == "nuvio"
                val apiKey = if (preferNuvio) settings.nuvioTmdbKey else settings.tmdbKey
                val display = if (original.id > 0 || original.anilist) original
                    else catalog.resolveNuvioTitle(original, apiKey) ?: return false
                val language = settings.exploreLanguage
                val inline = if (display.anilist) anime.details(display).inlineEpisodes else null
                val rows = inline ?: catalog.episodes(display, season, apiKey, language)
                var nextSeason = season
                val next = rows.filter { it.number > number }.minByOrNull(TmdbEpisode::number)
                    ?: if (display.anilist) null else {
                        nextSeason = catalog.seasons(display, apiKey, language).filter { it.number > season }
                            .minOfOrNull(TmdbSeason::number) ?: return false
                        catalog.episodes(display, nextSeason, apiKey, language).minByOrNull(TmdbEpisode::number)
                    } ?: return false
                queueCatalogEpisode(display, TmdbEpisodeSelection(TmdbSeason(nextSeason, "Season $nextSeason"), next), preferNuvio)
            }
        }
    }

    fun playPartyRoom(room: PartyMediaSelection) {
        quickPlayFrom(room.item, null) {
            val kind = if (room.item.kind == MediaKind.movie) "movie" else "tv"
            val tmdbId = room.item.tmdbId ?: room.item.imdbId?.let { imdb ->
                if (hasTmdbCatalog(settings.tmdbKey)) tmdbLookup { catalog.tmdbIdForImdb(imdb, kind, settings.tmdbKey) } else null
            }
            val display = room.item.copy(tmdbId = tmdbId).toTmdbTitle()
                ?: TmdbTitle(0, kind, room.item.title, room.item.posterUrl, room.item.bannerUrl, "", room.item.description.orEmpty(), room.item.imdbId)
            val episode = if (room.season != null && room.episode != null) {
                TmdbEpisodeSelection(TmdbSeason(room.season, "Season ${room.season}"),
                    TmdbEpisode(room.episode, room.episodeTitle.orEmpty(), null, null, null, null))
            } else null
            val resolved = kotlinx.coroutines.withTimeoutOrNull(45_000) {
                channelFlow {
                    launch {
                        tmdbLookup { playTmdbTitle(display, episode, allowOffline = false) }?.let { send(it) }
                    }
                    if (installedAddons.any { it.enabled && it.hasResource("stream") }) launch {
                        tmdbLookup { playFromPartyCatalog(display, room.season, room.episode) }?.let { send(it) }
                    }
                    if (nuvioRepos.isNotEmpty()) launch {
                        tmdbLookup { playTmdbTitle(display, episode, nuvioOnly = true, allowOffline = false) }?.let { send(it) }
                    }
                }.firstOrNull()
            }
            val liveRoom = partyRoom.selection() ?: room
            resolved?.copy(item = resolved.item.copy(imdbId = room.item.imdbId ?: resolved.item.imdbId,
                tmdbId = tmdbId ?: resolved.item.tmdbId), startPositionMs = liveRoom.positionMs, startPaused = liveRoom.paused,
                skipFindingScreen = true)
        }
    }

    val addonHero = HeroActions<AddonMedia>(
        open = { addonTitle = it },
        play = { title -> quickPlayFrom(title.item, { launch ->
            addonTitle = title
            rememberPlayedSeason(launch, title.key)
        }, chooseSource = true) { playAddonTitle(title) } },
        isSaved = { title -> bookmarks.any { it.url == title.item.url } },
        toggleSaved = { title -> library.setBookmarked(title.item, bookmarks.none { it.url == title.item.url }) },
    )

    val overrideAddonHero = addonHero.copy(
        open = { title -> addonTitle = title.asHomeCatalogTitle() },
        play = { title -> addonHero.play(title.asHomeCatalogTitle()) },
        toggleSaved = { title -> addonHero.toggleSaved(title.asHomeCatalogTitle()) },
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

    fun openCatalogLinks(display: TmdbTitle, episode: TmdbEpisodeSelection?, logo: String?, position: Long? = null,
        allowSessionReplay: Boolean = true, resumeHistory: HistoryItem? = null) {
        val parent = (resumeHistory?.parentItem() ?: display.toMediaItem()).copy(logoUrl = logo)
        val target = episode?.let { catalogSourceEpisode(it.season, it.episode) }
        val loadAnimeEpisodes: (suspend () -> List<MediaEpisode>)? =
            if (display.anilist && episode != null) ({
                anime.details(display).inlineEpisodes.orEmpty().map { catalogSourceEpisode(episode.season, it) }
            }) else null
        val page = CatalogLinkPage(detailDiscovery, discoveryCache, display, parent, target, position,
            animeEpisodes = loadAnimeEpisodes, resumeHistory = resumeHistory)
        val key = LinkPageKey(parent.url, target?.season, target?.episode)
        quickPlayFrom(page.item, detailReturnAction(), chooseSource = true, linkKey = key,
            resumePosition = position, catalogPage = page, allowSessionReplay = allowSessionReplay) { null }
    }
    fun openAddonCatalogLinks(media: AddonMedia, item: MediaItem, episode: MediaEpisode?, position: Long?,
        allowSessionReplay: Boolean = true, resumeHistory: HistoryItem? = null) {
        val catalogPage = CatalogLinkPage(detailDiscovery, discoveryCache, item.discoveryTitle(), item, episode, position, media,
            resumeHistory = resumeHistory)
        quickPlayFrom(catalogPage.item, detailReturnAction(), chooseSource = true,
            linkKey = LinkPageKey(item.url, episode?.season, episode?.episode, episode?.url),
            resumePosition = position, catalogPage = catalogPage, allowSessionReplay = allowSessionReplay) { null }
    }

    fun resumeHistory(entry: HistoryItem) {
        if (playing != null || pendingPlayback != null) return
        val parent = entry.parentItem()
        val source = entry.playbackDiscovery() ?: parent.source
        val season = entry.season ?: entry.item.playbackSeason
        fun addonResumeEpisode(media: AddonMedia): MediaEpisode? =
            entry.resumeEpisode(media.item.episodes) ?: entry.catalogEpisodeSelection()?.let { selection ->
                val restored = catalogSourceEpisode(selection.season, selection.episode)
                val token = entry.resumeEpisodeToken ?: entry.item.url
                    .takeIf { it.startsWith(parent.url + ":") }?.removePrefix(parent.url + ":")
                restored.copy(url = token ?: "${media.id}:${restored.season}:${restored.episode}")
            }
        if (settings.catalogOnlyHome && (source in setOf("cloudstream", "nuvio", "stremio") || parent.source == "cloudstream")) {
            val addon = addons.bookmarkedMedia(parent)
            if (addon != null) {
                addonTitle = addon.asHomeCatalogTitle()
                season?.let { detailSeasons[addon.key] = it }
                openAddonCatalogLinks(addon, addon.item.asHomeCatalogTitle(), addonResumeEpisode(addon), entry.position,
                    resumeHistory = entry)
            } else {
                val title = parent.toTmdbTitle() ?: parent.discoveryTitle()
                openCatalogDetails(title)
                season?.let { detailSeasons[title.key] = it }
                openCatalogLinks(title, entry.catalogEpisodeSelection(), entry.item.logoUrl, entry.position,
                    resumeHistory = entry)
            }
            return
        }
        if (parent.syncData["nuvoraCloudProgress"] != null && entry.savedStream() == null &&
            !entry.usesCatalogPlayback()) {
            val title = parent.toTmdbTitle()
            if (title != null) {
                openCatalogDetails(title, showAllSources = true)
                season?.let { detailSeasons[title.key] = it }
                resumeEntry = entry
                return
            }
        }
        if (entry.usesCatalogPlayback()) {
            val original = addons.bookmarkedMedia(parent).takeIf { parent.isHomeCatalogTitle }
            if (original != null) {
                addonTitle = original.asHomeCatalogTitle()
                season?.let { detailSeasons[original.key] = it }
                openAddonCatalogLinks(original, original.item.asHomeCatalogTitle(), addonResumeEpisode(original), entry.position,
                    allowSessionReplay = false)
                return
            }
            val title = parent.toTmdbTitle() ?: parent.discoveryTitle()
            openCatalogDetails(title)
            season?.let { detailSeasons[title.key] = it }
            openCatalogLinks(title, entry.catalogEpisodeSelection(), entry.item.logoUrl, entry.position,
                allowSessionReplay = false)
            return
        }
        if (source == "nuvio" || source == "stremio") {
            val display = parent.toTmdbTitle() ?: parent.discoveryTitle()
            val original = if (source == "stremio") addons.bookmarkedMedia(parent) else null
            val episode = entry.catalogEpisodeSelection()
            var resolvedTitle: TmdbTitle? = null
            fun showDetail(resolved: PlaybackLaunch? = null) {
                if (original != null) {
                    addonTitle = original
                    season?.let { detailSeasons[original.key] = it }
                } else {
                    val recovered = resolved?.let { HistoryItem(it.item, 0, 0).parentItem().toTmdbTitle() }
                    val title = display.takeIf { it.id > 0 } ?: recovered ?: resolvedTitle
                    if (title != null) {
                        openCatalogDetails(title, nuvioOnly = source == "nuvio")
                        season?.let { detailSeasons[title.key] = it }
                    }
                }
            }
            showDetail()
            quickPlayFrom(entry.item, { showDetail(it) }, chooseSource = true, linkKey = LinkPageKey(entry.item),
                resumePosition = entry.position, onCloseLinks = { showDetail() }) {
                val launch = if (source == "stremio") {
                    val media = original ?: addons.savedDiscoveryMedia(parent) ?: addons.mediaFromImdb(parent) ?: partyCatalogMedia(display)
                    media?.let { playAddonTitle(it, entry) }
                } else if (display.kind == "tv" && episode == null) null
                else playTmdbTitle(display, episode, nuvioOnly = true, allowOffline = false)
                resolvedTitle = launch?.let { HistoryItem(it.item, 0, 0).parentItem().toTmdbTitle() }
                launch?.copy(startPositionMs = entry.position, explicitResume = true)
            }
            return
        }
        if (parent.source == "cloudstream" && replaySession(LinkPageKey(entry.item), null, entry.position, catalog = false)) {
            playbackReturnItem = parent
            return
        }
        val cached = quickHistoryPlayback(entry, providers, providerCatalog, addons, nuvio, nuvioRuntime, catalog, settings.nuvioTmdbKey)
        if (cached != null) {
            launchPlayback(cached)
            playbackReturnItem = entry.parentItem().takeIf { playing != null }
        } else checkingResume = entry
    }
    LaunchedEffect(checkingResume) {
        val entry = checkingResume ?: return@LaunchedEffect
        val metered = context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        val preference = if (metered) settings.mobileQuality else settings.wifiQuality
        val parent = entry.parentItem()
        val launch = resolveHistoryPlayback(entry, providers, providerCatalog, addons, downloads, preference, settings.qualityFilter)
            ?: if (entry.savedStream()?.appLocalMedia == true && parent.source !in setOf("cloudstream", "stremio")) {
                val episode = entry.catalogEpisodeSelection()
                parent.toTmdbTitle()?.takeIf { entry.item.playbackEpisode == null || episode != null }?.let { title ->
                    playTmdbTitle(title, episode, nuvioOnly = parent.syncData["nuvoraDiscovery"] == "nuvio")
                        ?.copy(startPositionMs = entry.position, explicitResume = true)
                }
            } else null
        if (checkingResume != entry) return@LaunchedEffect
        checkingResume = null
        if (launch != null) {
            launchPlayback(launch)
            playbackReturnItem = parent.takeIf { playing != null }
            return@LaunchedEffect
        }
        if (parent.source in setOf("tmdb", "anilist", "party", "stremio") || entry.playbackDiscovery() == "stremio") {
            val title = parent.toTmdbTitle() ?: parent.discoveryTitle()
            val episode = entry.catalogEpisodeSelection()
            val resolved = tmdbLookup { playTmdbTitle(title, episode, allowOffline = false) }
                ?: tmdbLookup { playTmdbTitle(title, episode, nuvioOnly = true, allowOffline = false) }
                ?: tmdbLookup { playFromPartyCatalog(title, entry.season, entry.episode) }
            if (resolved != null && playing == null) {
                launchPlayback(resolved.copy(startPositionMs = entry.position, explicitResume = true))
                playbackReturnItem = parent
                return@LaunchedEffect
            }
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
        seasonDownloads.hideProgress()
        checkingResume = null
        pendingPlayback?.stopScan()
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
        page = Destination.Downloads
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
                        item.posterUrl.takeIf(String::isNotBlank), item.kind, item.year,
                        contentType = item.syncData["providerContentType"], posterHeaders = item.headers)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    android.widget.Toast.makeText(context, failure.message ?: "Couldn't open the watchlist title",
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                val nuvioSource = item.syncData["nuvoraDiscovery"] == "nuvio"
                openCatalogDetails(item.toTmdbTitle(), nuvioOnly = nuvioSource, showAllSources = !nuvioSource || item.isHomeCatalogTitle)
            }
        }
    }
    var playbackInstance by remember { mutableIntStateOf(0) }
    val currentVideo = playing
    var mountedPlaybackInstance by remember(currentVideo != null) { mutableIntStateOf(-1) }
    val playerMounted = currentVideo != null && mountedPlaybackInstance == playbackInstance
    val playerOpening = currentVideo != null || pendingPlayback?.opensPlayerDirectly == true || checkingResume != null
    SideEffect { setPlaybackActive(playerOpening) }
    val owner = LocalContext.current.findActivity() as? androidx.lifecycle.LifecycleOwner
    val lifecycleState = owner?.lifecycle?.currentStateFlow?.collectAsState()?.value
    val inPip by pip.inPip.collectAsState()
    val started = lifecycleState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) != false
    val resumed = lifecycleState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) != false
    var pipExitGrace by remember { mutableStateOf(false) }
    LaunchedEffect(inPip) {
        if (inPip) pipExitGrace = true
        else if (pipExitGrace) {
            delay(400L)
            pipExitGrace = false
        }
    }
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
    val homeVisible = resumed && !inPip && !playerOpening && (page == Destination.Home || page == Destination.Explore) &&
        selected == null && providerTitle == null && addonTitle == null
    val latestStudioLibrary by rememberUpdatedState(studioLibrary)
    val studioCatalogVisible = homeVisible && page == Destination.Explore && browseMode == ExploreMode.movies
    LaunchedEffect(studio, studioCatalogVisible, studioSettings, settings.tmdbKey, settings.personalizedHome) {
        if (studioCatalogVisible && (studioSettings.daily || settings.personalizedHome)) {
            while (true) {
                if (studioSettings.daily) tmdbLookup { studio.refreshDaily(latestStudioLibrary, settings.tmdbKey) }
                if (settings.personalizedHome) tmdbLookup { studio.refreshForYou(latestStudioLibrary, settings.tmdbKey) }
                delay(30 * 60_000L)
            }
        }
    }
    LaunchedEffect(tracking, visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            try { tracking.syncPending() } catch (_: java.io.IOException) { delay(30_000) }
        }
    }
    val television = usesTelevisionLayout()
    val waitingWindow by providers.extensionScreens.waiting.collectAsState()
    val providerWindowOpen = waitingWindow != null
    ActivityImmersiveMode(
        !providerWindowOpen && wantsImmersiveMode(playerOpening, television, settings.televisionFullscreen),
        hideStatusBar = !providerWindowOpen && LocalMobileFullscreen.current,
    )
    val handingOffSource = currentVideo != null
    val landscapeReady = PlaybackLandscapeReady(playerOpening, isTelevision(context))
    val sourcePage: @Composable (PendingPlayback) -> Unit = { request ->
        val catalogPage = request.catalogPage
        val catalogSources = remember(catalogPage, installedProviders, nuvioRepos, installedAddons) {
            if (catalogPage == null) emptyList() else buildList {
                if (installedProviders.isNotEmpty()) add(CatalogSource.Cloudstream)
                if (catalogPage.hasNuvioSources(nuvioRepos)) add(CatalogSource.Nuvio)
                if (catalogPage.hasInlineStremioSources || installedAddons.any { it.enabled && it.hasResource("stream") }) {
                    add(CatalogSource.Stremio)
                }
            }
        }
        ResolvingPlayback(request, catalog, scope, preferredQuality, settings, catalogSources, providerIcon = { stream ->
            when (stream.catalogSource()) {
                CatalogSource.Cloudstream -> providerRefs.firstOrNull { it.name == stream.providerName }?.iconUrl
                CatalogSource.Nuvio -> nuvioRepos.asSequence().flatMap { it.scrapers.asSequence() }
                    .firstOrNull { "nuvio:${it.id}" == stream.addonOrigin }?.iconUrl
                CatalogSource.Stremio -> installedAddons.firstOrNull { it.streamOrigin == stream.addonOrigin }?.streamIcon()
            }
        }, close = {
            request.stopScan()
            if (request.chooseSource) linkPageKey?.let { linkSessions.save(it, request) }
            pendingPlayback = null
        }, handingOff = handingOffSource) { launch ->
            if (playing != null) return@ResolvingPlayback
            if (!request.chooseSource || request.prepared == null) pendingPlayback = null
            if (resumeEntry != null) {
                playbackReturnItem = resumeEntry?.parentItem()
                resumeEntry = null
            }
            playbackReturnToDetail = request.returnToDetail
            playing = launch
            launch.item.syncData["providerKey"]?.let(providers::recordProviderUse)
        }
    }
    val latestSourcePage by rememberUpdatedState(sourcePage)
    val linksOverlay = remember {
        movableContentOf<PendingPlayback> { request -> latestSourcePage(request) }
    }
    val scanOwner = pendingPlayback
    DisposableEffect(scanOwner) {
        onDispose { scanOwner?.stopScan() }
    }
    // A PiP exit can report portrait bounds before the landscape layout arrives.
    val linkHandoff = handingOffSource && pendingPlayback?.let { it.chooseSource && !it.autoSelectSource } == true
    val rotating = !landscapeReady && !inPip && !playerMounted && !linkHandoff
    val links = pendingPlayback?.takeIf { it.chooseSource && !it.autoSelectSource && !inPip && (!handingOffSource || rotating) }
    val rotatingFromDetail = rotating && links == null &&
        (selected != null || providerTitle != null || addonTitle != null || nuvioTitle != null)
    if (rotating && !rotatingFromDetail) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
        BackHandler {
            if (pendingPlayback?.opensPlayerDirectly == true) pendingPlayback = null
            playing = null
            playbackReturnItem = null
            playbackReturnToDetail = null
        }
        links?.let { linksOverlay(it) }
        return
    }
    if (!started && !inPip && playerOpening && !(playerMounted && pipExitGrace)) return
    val keepTvDetailBehindPlayer = television && !inPip && !rotating && playerOpening &&
        (selected != null || providerTitle != null || addonTitle != null || nuvioTitle != null)
    val playbackContent: @Composable () -> Unit = playbackContent@{
        checkingResume?.takeUnless { rotating }?.let { entry ->
            BackHandler { checkingResume = null }
            Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
                TextButton(onClick = { checkingResume = null },
                    modifier = Modifier.align(Alignment.TopStart).tvFocusHighlight()) {
                    ActionLabel(appStringResource(R.string.setup_previous))
                }
                Text(playbackDisplayTitle(entry.item), Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                    color = Color.White, maxLines = 1)
            }
            return@playbackContent
        }
        pendingPlayback?.takeIf { it.opensPlayerDirectly && currentVideo == null && !rotating }?.let {
            sourcePage(it)
            return@playbackContent
        }
        if (currentVideo != null && !rotating) {
            key(playbackInstance) {
                SideEffect { mountedPlaybackInstance = playbackInstance }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    PlaybackScreen(currentVideo, history, catalog, settings, repository, subtitleSearch, pip, tracking.debrid,
                        smartDownloadRepository = downloads,
                        smartDownloadNext = ::smartDownloadNext,
                        partyRoom = partyRoom,
                        onSourcePlayed = { source ->
                            source.addonOrigin?.let { origin ->
                                if (origin.startsWith("nuvio:")) nuvio.recordSourceUse(origin.removePrefix("nuvio:"))
                                else addons.recordSourceUse(origin)
                            }
                        },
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
                        }) { finished ->
                        val lastItem = finished.item
                        val lastEpisode = finished.initialEpisode
                        val directCatalog = lastItem.syncData["catalogLinkPage"] == "true" &&
                            (pendingPlayback?.autoSelectSource ?: settings.hideCatalogLinkPage)
                        linkSessions.rememberPlayback(finished, directCatalog)
                        pendingPlayback?.stopScan()
                        pendingPlayback?.takeIf { it.chooseSource }?.let { request ->
                            linkPageKey?.let { linkSessions.save(it, request) }
                        }
                        if (pendingPlayback?.autoSelectSource == true) pendingPlayback = null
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
            }
            return@playbackContent
        }
    }
    if (playerOpening && !rotating && !keepTvDetailBehindPlayer) {
        playbackContent()
        links?.let { linksOverlay(it) }
        return
    }
    val subpages = setOf(Destination.CloudStream, Destination.Stremio, Destination.Nuvio, Destination.Accounts, Destination.NuvioAccount, Destination.Player, Destination.Misc, Destination.CatalogSettings, Destination.Party, Destination.HomeRows, Destination.AiStudio, Destination.AiSettings)
    var returnFromStudio by remember { mutableStateOf(false) }
    LaunchedEffect(page) {
        if (page != studioReturn) returnFromStudio = page == Destination.AiStudio ||
            page == Destination.AiSettings && studioSettingsReturn == Destination.AiStudio
    }
    val subpage = page in subpages
    val catalogPreview = BuildConfig.CATALOG_PREVIEW
    val previewEnabled = catalogPreview.isNotEmpty()
    val navigationOwner = when {
        page == Destination.AiStudio -> studioReturn
        page == Destination.AiSettings -> if (studioSettingsReturn == Destination.AiStudio) studioReturn else Destination.Settings
        subpage -> Destination.Settings
        else -> page
    }
    val navigationPage = if ((previewEnabled || settings.catalogOnlyHome) && navigationOwner == Destination.Explore) Destination.Home else navigationOwner
    val primary = Destination.entries.filterNot {
        it in subpages || television && it == Destination.Downloads || (previewEnabled || settings.catalogOnlyHome) && it == Destination.Explore
    }
    var searchFromHome by rememberSaveable { mutableStateOf(false) }
    var searchFocusRequest by remember { mutableIntStateOf(0) }
    var focusHomeSearchButton by remember { mutableStateOf(false) }
    val homeSearchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    fun returnToHomeFromSearch() {
        searchFromHome = false
        focusHomeSearchButton = true
        page = homePage
    }
    BackHandler(subpage) {
        page = when (page) {
            Destination.NuvioAccount -> Destination.Accounts
            Destination.AiSettings -> studioSettingsReturn
            Destination.AiStudio -> studioReturn
            else -> Destination.Settings
        }
    }
    BackHandler(page == Destination.Search && searchFromHome, onBack = ::returnToHomeFromSearch)
    BackHandler(page != homePage && !subpage && !(page == Destination.Search && searchFromHome)) {
        page = homePage
    }
    LaunchedEffect(providerWindowOpen) {
        if (providerWindowOpen) sourcePickerOpen = false
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(
        if (television) Modifier.padding(LocalTvOverscan.current) else Modifier
    )) {
        val wide = television || maxWidth >= tabletLayoutWidth
        val pick: (Destination) -> Unit = {
            if (it == Destination.Search) searchFocusRequest++
            searchFromHome = false
            focusHomeSearchButton = false
            sourcePickerOpen = false
            page = if (it == Destination.Home) homePage else it
        }
        val sourcePicker = if (pickerPreview && !settings.catalogOnlyHome && page in setOf(Destination.Home, Destination.Explore)) {
            val sheetState = key(sourcePickerSession) {
                rememberModalBottomSheetState(skipPartiallyExpanded = true)
            }
            HomeSourcePicker(sourcePickerOpen && !providerWindowOpen, { open ->
                if (open && !providerWindowOpen && !sourcePickerOpen) sourcePickerSession++
                sourcePickerOpen = open && !providerWindowOpen
            }, sheetState) { mode ->
                sourcePickerOpen = false
                repository.setCatalogPreviewHome(mode)
                catalogHome = mode != null
                page = if (catalogHome) Destination.Explore else Destination.Home
            }
        } else null
        val openPreviewCatalog: (ExploreMode) -> Unit = { mode ->
            repository.setExploreMode(mode)
            pick(Destination.Explore)
        }
        val returnToProviders: () -> Unit = { pick(Destination.Home) }
        var expandedCollection by remember(page) { mutableStateOf(false) }
        val setExpandedCollection: (Boolean) -> Unit = remember(page) { { expandedCollection = it } }
        val contentFocus = remember { FocusRequester() }
        val railFocus = remember { FocusRequester() }
        val bannerFocus = remember { FocusRequester() }
        LaunchedEffect(television, page) {
            if (television && page in subpages) {
                withFrameNanos { }
                runCatching { contentFocus.requestFocus() }
            }
        }
        val floatingNav = settings.floatingNavigation == true
        val floatingBottomBar = !wide && floatingNav
        val keyboardVisible = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        val canCompactNav = floatingBottomBar && !keyboardVisible && !sourcePickerOpen && when (page) {
            Destination.Home, Destination.Explore, Destination.Search, Destination.Watchlist, Destination.Downloads -> true
            else -> false
        }
        val navScrollKey = Triple(page, browseMode, canCompactNav)
        var compactNav by remember(navScrollKey) { mutableStateOf(false) }
        val navScroll = rememberScrollDirection(navScrollKey, threshold = 28.dp) { compactNav = it }
        val systemInsets = ScaffoldDefaults.contentWindowInsets.exclude(browsingStatusBarInsets())
        val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val floatingEndSpace = if (floatingBottomBar && !keyboardVisible) 68.dp + navigationInset else 0.dp
        val window = LocalContext.current.findActivity()?.window
        DisposableEffect(window, floatingBottomBar) {
            val restoreContrast = if (android.os.Build.VERSION.SDK_INT >= 29 && floatingBottomBar && window != null) {
                window.isNavigationBarContrastEnforced.also { window.isNavigationBarContrastEnforced = false }
            } else null
            onDispose {
                if (android.os.Build.VERSION.SDK_INT >= 29 && restoreContrast != null) {
                    window?.isNavigationBarContrastEnforced = restoreContrast
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalFloatingNavEndSpace provides floatingEndSpace) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = if (floatingBottomBar) systemInsets.exclude(WindowInsets.navigationBars) else systemInsets,
            snackbarHost = { AppNoticeOverlay(notices, wide, bottomSpace = floatingEndSpace) },
            bottomBar = {
                if (!wide && !floatingNav) CompactNavigation(primary, navigationPage, floating = false, pick = pick)
            },
        ) { insets ->
            Row(Modifier.fillMaxSize().padding(insets).then(
                if (floatingBottomBar) Modifier.consumeWindowInsets(insets).imePadding() else Modifier
            ).then(if (canCompactNav) Modifier.nestedScroll(navScroll) else Modifier)) {
                if (wide) {
                    val railSelection = when (page) {
                        Destination.AiStudio, Destination.AiSettings -> navigationPage
                        else -> if (subpage) Destination.Settings else navigationPage
                    }
                    if (television) {
                        AppSidebar(primary, railSelection, railFocus, floating = settings.floatingNavigation == true, enterContent = {
                            val bannerPage = page == Destination.Home || page == Destination.Explore
                            val enteredBanner = bannerPage && runCatching { bannerFocus.requestFocus() }.getOrDefault(false)
                            enteredBanner || contentFocus.requestFocus()
                        }, open = pick)
                    } else {
                        val floating = settings.floatingNavigation == true
                        val railCorner = RoundedCornerShape(28.dp)
                        val railModifier = if (floating) Modifier.padding(horizontal = 8.dp).clip(railCorner)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .8f)) else Modifier
                        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                            NavigationRail(modifier = railModifier,
                                containerColor = if (floating) Color.Transparent else MaterialTheme.colorScheme.surface) {
                                primary.forEach { destination ->
                                    NavigationRailItem(railSelection == destination, { pick(destination) },
                                        icon = { DestinationIcon(destination) },
                                        label = { ActionLabel(appStringResource(destination.label), maxLines = 1, maxWidth = 96.dp) })
                                }
                            }
                        }
                    }
                }
                val contentArea = if (television) {
                    Modifier.focusRequester(contentFocus)
                        .focusProperties {
                            onExit = {
                                if (requestedFocusDirection == FocusDirection.Left && railFocus.requestFocus()) {
                                    cancelFocusChange()
                                }
                            }
                        }
                        .focusRestorer().focusGroup()
                        .padding(end = if (expandedCollection) 0.dp else 18.dp,
                            top = if (expandedCollection) 0.dp else 12.dp, bottom = 8.dp)
                } else Modifier
                Column(Modifier.weight(1f).fillMaxHeight().then(contentArea)) {
                    StartupRecoveryBanner(StartupJob.Providers, providerRecovery)
                    StartupRecoveryBanner(StartupJob.Downloads, downloadRecovery)
                    val route = if (page == Destination.Search && searchFromHome) "provider-search" else page.name
                    val ownHeader = page in setOf(Destination.Home, Destination.Explore)
                    val showTitle = page !in setOf(Destination.Home, Destination.Explore, Destination.Search,
                        Destination.CloudStream, Destination.Stremio, Destination.Nuvio, Destination.NuvioAccount)
                    val inset = if (!ownHeader && !showTitle && page != Destination.NuvioAccount) Modifier.browsingStatusBarPadding() else Modifier
                    val homeDiscovery: @Composable () -> Unit = {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (settings.personalizedHome) HomeCardRow("home:for-you", "catalog") {
                                PersonalizedShelf(catalog) { openCatalogDetails(it) }
                            }

                        }
                    }
                    val extraCatalogRows = remember(addonCatalogOptions, catalogOverride) {
                        addonCatalogOptions.filter { it.enabled && it.streamOrigin != catalogOverride?.streamOrigin }
                            .flatMap { addon -> addon.catalogs.filter { it.requiredOptions.isEmpty() }.map { CatalogRow(addon, it) } }
                            .associateBy { "catalog-home:${it.key}" }
                    }
                    val extraTmdbRows = remember(catalogOverride) {
                        if (catalogOverride == null) emptyMap() else ExploreShelf.entries.filterNot { it == ExploreShelf.Hero }
                            .associateBy { "catalog-tmdb:${it.name}" }
                    }
                    val extraHomeKeys = remember(settings.extraHomeRows, settings.homeRowOrder, studioHomeRows,
                        extraCatalogRows, extraTmdbRows) {
                        val eligible = settings.extraHomeRows.filter { key ->
                            key in extraCatalogRows || key in extraTmdbRows ||
                                key.startsWith("cloud-row:")
                        } + studioHomeRows.keys
                        (settings.homeRowOrder + eligible).distinct().filter { it in eligible }
                    }
                    var expandedExtra by rememberSaveable(catalogOverride?.streamOrigin) { mutableStateOf<String?>(null) }
                    val extraHomeRow: @Composable (String, Int) -> Unit = { rowKey, refresh ->
                        val addonRow = extraCatalogRows[rowKey]
                        val tmdbRow = extraTmdbRows[rowKey]
                        val aiRow = studioHomeRows[rowKey]
                        when {
                            aiRow != null -> HomeCardRow(aiRow.homeKey, "ai") {
                                AiStudioHomeRow(aiRow, catalog, {
                                    studioReturn = page
                                    studioShelfOnEntry = aiRow.id
                                    pick(Destination.AiStudio)
                                }) { openCatalogDetails(it) }
                            }
                            addonRow != null -> HomeCardRow(rowKey, "catalog", "catalog:${addonRow.addon.streamOrigin}") {
                                AddonCatalogShelf(addons, catalog, addonRow, null, null,
                                    { addonTitle = it.asHomeCatalogTitle() }, refresh) { expandedExtra = rowKey }
                            }
                            tmdbRow != null -> HomeCardRow(rowKey, "catalog") {
                                ExtraTmdbShelf(tmdbRow, catalog, settings, refresh,
                                    { openCatalogDetails(it) }) { expandedExtra = rowKey }
                            }
                            rowKey.startsWith("cloud-row:") ->
                                ProviderHomeShelf(rowKey, providerRefs, providerCatalog, catalog, settings.tmdbKey) { providerTitle = it }
                        }
                    }
                    val continueWatching: (@Composable () -> Unit)? =
                        if (page == Destination.Explore) {
                            {
                                if (settings.recordHistory && watching.isNotEmpty()) CatalogContinueWatchingShelf(watching.take(30), catalog, ::resumeHistory,
                                    remove = { history.remove(it.item.url) },
                                    info = { openSaved(it.parentItem()) },
                                    clear = history::clearProgress)
                                if (browseMode == ExploreMode.movies && catalogOverride != null) {
                                    Column(Modifier.padding(top = if (settings.recordHistory && watching.isNotEmpty()) 16.dp else 0.dp)) {
                                        homeDiscovery()
                                    }
                                }
                            }
                        } else null
                    CompositionLocalProvider(
                        LocalTelevisionBannerFocus provides bannerFocus.takeIf { television && ownHeader },
                        LocalTelevisionRailFocus provides railFocus.takeIf { television },
                        LocalPreviewCatalogPicker provides openPreviewCatalog.takeIf { previewEnabled },
                        LocalPreviewProviderHome provides returnToProviders.takeIf { previewEnabled },
                        LocalHomeSourcePicker provides sourcePicker,
                        LocalProviderWindowOpen provides providerWindowOpen,
                        LocalHomeCatalogName provides homeCatalogName,
                        LocalCatalogOnlyHome provides settings.catalogOnlyHome,
                        LocalCatalogSearchRoute provides (settings.catalogOnlyHome && page == Destination.Search),
                        LocalHomeCatalogChoices provides HomeCatalogChoices(catalogOverride?.streamOrigin ?: "tmdb",
                            listOf("tmdb" to "TMDB") + installedAddons.filter {
                                it.enabled && it.hasHomeCatalog() && it.streamOrigin !in settings.hiddenHomeCatalogs
                            }.map { it.streamOrigin to it.name }, repository::setCatalogHomeSource),
                        LocalCatalogContinueWatching provides continueWatching,
                        LocalContinueWatchingCover provides settings.continueWatchingCover,
                        LocalForYouStudioShelf provides studioShelves.firstOrNull { it.id == ForYouStudioShelf },
                        LocalTvExpandedCollection provides setExpandedCollection.takeIf { television },
                    ) {
                        val entrance = if (pickerPreview && ownHeader && !returnFromStudio) Modifier else Modifier.pageEntrance(
                            route, slideFromSide = page == Destination.AiStudio, slideBack = page == studioReturn && returnFromStudio,
                        )
                        Column(Modifier.weight(1f).fillMaxWidth().then(entrance).then(inset)) {
                            if (showTitle) TopAppBar(
                                windowInsets = TopAppBarDefaults.windowInsets.union(browsingStatusBarInsets()),
                                title = { Text(appStringResource(page.label), maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                navigationIcon = {
                                    if (page == Destination.AiStudio || page == Destination.AiSettings) {
                                        IconButton(onClick = { pick(if (page == Destination.AiStudio) studioReturn else studioSettingsReturn) },
                                            modifier = Modifier.tvIconFocus()) {
                                            Icon(painterResource(R.drawable.ic_action_back), appStringResource(R.string.setup_previous))
                                        }
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                            )
                            if (!settings.catalogOnlyHome && catalogPreview == "tabs" && page in setOf(Destination.Home, Destination.Explore)) {
                                PreviewCatalogChips(browseMode.takeIf { page == Destination.Explore },
                                    returnToProviders, openPreviewCatalog)
                            }
                            if (!settings.catalogOnlyHome && catalogPreview == "search" && page == Destination.Search && !searchFromHome) {
                                PreviewCatalogChips(pick = openPreviewCatalog)
                            }
                            val contentPage = if (settings.catalogOnlyHome && (page == Destination.Home || page == Destination.Search))
                                Destination.Explore else page
                            when (contentPage) {
                                Destination.Home, Destination.Search -> routeState.SaveableStateProvider(route) {
                                    ProviderBrowseScreen(providers, providerCatalog, artwork = catalog, tmdbKey = settings.tmdbKey,
                                        search = page == Destination.Search,
                                        remote = television, searchHistory = searchHistory,
                                        foreground = selected == null && providerTitle == null && addonTitle == null && nuvioTitle == null,
                                        focusSearchOnEntry = page == Destination.Search,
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
                                        openDownloads = { pick(Destination.Downloads) },
                                        rowOrder = settings.homeRowOrder,
                                        hiddenRows = settings.hiddenHomeRows,
                                        addons = addons.takeIf { installedAddons.any { it.enabled } },
                                        nuvioKey = settings.nuvioTmdbKey.takeIf { key ->
                                            hasTmdbCatalog(key) && nuvioRepos.any { repo -> repo.scrapers.any { it.android && it.enabled } }
                                        },
                                        nuvioBadge = nuvioRepos.flatMap { it.scrapers }
                                            .filter { it.enabled && it.android }.maxByOrNull { nuvio.sourceUsage(it.id) }
                                            ?.let { it.name to it.iconUrl },
                                        openAddon = {
                                            openCatalogDetails(null)
                                            providerTitle = null
                                            addonTitle = it
                                        },
                                        openNuvio = { title ->
                                            providerTitle = null
                                            addonTitle = null
                                            openCatalogDetails(title, nuvioOnly = true)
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
                                    routeState.SaveableStateProvider(browseMode.name) {
                                        when (browseMode) {
                                            ExploreMode.movies, ExploreMode.nuvio -> {
                                                val catalogSlot = browseMode == ExploreMode.movies
                                                val replacement = catalogOverride.takeIf { catalogSlot }
                                                val nuvioOnly = !catalogSlot
                                                val expandedAddon = extraCatalogRows[expandedExtra]
                                                val expandedTmdb = extraTmdbRows[expandedExtra]
                                                if (catalogSlot && expandedAddon != null) {
                                                    AddonCatalogGrid(expandedAddon, addons, catalog, null, null,
                                                        { addonTitle = it.asHomeCatalogTitle() }) { expandedExtra = null }
                                                } else if (catalogSlot && expandedTmdb != null) {
                                                    BackHandler { expandedExtra = null }
                                                    ExploreGrid(expandedTmdb.label, null, TmdbTitle::key,
                                                        load = { number -> expandedTmdb.load(catalog, settings.tmdbKey,
                                                            settings.exploreLanguage, ExploreFilters(), number) },
                                                        close = { expandedExtra = null }) { title, focus ->
                                                        PosterCard(title, catalog, false, focus.fillMaxWidth(), catalogCard = true) {
                                                            openCatalogDetails(title)
                                                        }
                                                    }
                                                } else if (replacement != null) {
                                                    key(replacement.streamOrigin) {
                                                        AddonExploreScreen(addons, catalog, searchHistory, settings.tmdbKey,
                                                            pickMode = repository::setExploreMode, heroActions = overrideAddonHero,
                                                            catalogOverride = replacement.streamOrigin, extraRowKeys = extraHomeKeys,
                                                            rowOrder = settings.homeRowOrder, hiddenRows = settings.hiddenHomeRows,
                                                            extraHomeRow = extraHomeRow) { addonTitle = it.asHomeCatalogTitle() }
                                                    }
                                                } else ExploreScreen(settings, catalog, searchHistory,
                                                repository::setExploreLanguage, openSettings = {
                                                    openTmdbKeyOnEntry = true
                                                    pick(Destination.Accounts)
                                                },
                                                pickMode = repository::setExploreMode,
                                                heroActions = if (nuvioOnly) nuvioHero else tmdbHero,
                                                mode = browseMode,
                                                extraCatalogRow = extraHomeRow.takeIf { catalogSlot }, additionalHomeRows = extraHomeKeys.toSet()) {
                                                    openCatalogDetails(it, nuvioOnly, showAllSources = catalogSlot)
                                                }
                                            }
                                            ExploreMode.anime -> AnimeExploreScreen(anime, catalog, settings, searchHistory,
                                                repository::setAnimeTitleLanguage, repository::setExploreMode, tmdbHero) { openCatalogDetails(it) }
                                            ExploreMode.stremio -> AddonExploreScreen(addons, catalog, searchHistory, settings.tmdbKey,
                                                pickMode = repository::setExploreMode, heroActions = addonHero,
                                                rowOrder = settings.homeRowOrder, hiddenRows = settings.hiddenHomeRows) { addonTitle = it }
                                        }
                                    }
                                }
                                Destination.Downloads -> routeState.SaveableStateProvider(page.name) {
                                    DownloadsPanel(downloads, catalog) { item, stream -> launchPlayback(PlaybackLaunch(item, stream, skipFindingScreen = true)) }
                                }
                                Destination.Watchlist -> routeState.SaveableStateProvider(page.name) {
                                    WatchlistScreen(bookmarks, catalog,
                                        detailsVisible = selected != null || providerTitle != null || addonTitle != null,
                                        openStudio = {
                                            studioReturn = Destination.Watchlist
                                            studioShelfOnEntry = null
                                            pick(Destination.AiStudio)
                                        }, open = ::openSaved)
                                }
                                Destination.AiStudio -> routeState.SaveableStateProvider(page.name) {
                                    AiStudioScreen(studio, studioStore, catalog, settings.tmdbKey, studioLibrary, bookmarks,
                                        saveToWatchlist = library::setBookmarked, initialShelfId = studioShelfOnEntry, openSettings = {
                                            studioSettingsReturn = Destination.AiStudio
                                            pick(Destination.AiSettings)
                                        }, openTitle = { openCatalogDetails(it) })
                                }
                                Destination.AiSettings -> AiStudioSettings(studioStore, studio) { pick(studioSettingsReturn) }
                                Destination.HomeRows -> HomeRowsScreen(settings, repository, addonCatalogOptions, providerRefs, catalog,
                                    currentCatalog = catalogOverride, studioRows = studioHomeRows.values.toList(),
                                    close = { pick(Destination.Settings) })
                                Destination.NuvioAccount -> NuvioAccountPage(catalog, close = { pick(Destination.Accounts) },
                                    install = { address -> if (addons.installed.value.none { it.address == address }) addons.install(address) },
                                    backup = { createCloudBackup(repository, providers, nuvio, addons) },
                                    restore = { restoreCloudBackup(it, repository, providers, nuvio, addons) },
                                    syncViewing = { account ->
                                        val current = repository.settings.value
                                        syncNuvioViewingData(partyContext.applicationContext, account, library, history, catalog,
                                            current.tmdbKey, current.recordHistory, manual = true)
                                    })
                                Destination.Party -> WatchPartyLobby(partyRoom, catalog,
                                    watch = { room -> playPartyRoom(room) }, openAccount = { pick(Destination.Accounts) })
                                Destination.Settings, Destination.Player, Destination.Accounts, Destination.Misc, Destination.CatalogSettings, Destination.CloudStream,
                                Destination.Stremio, Destination.Nuvio -> routeState.SaveableStateProvider(page.name) {
                                    when (page) {
                                        Destination.CloudStream -> ProviderScreen(providers, catalog, providerCatalog,
                                            checkingUpdates = checkingExtensionUpdates, checkUpdates = ::checkExtensionUpdates)
                                        Destination.Stremio -> AddonsScreen(addons, catalog, downloads, history, seasonDownloads, open = ::launchPlayback,
                                            download = enqueue, bookmarked = { item -> bookmarks.any { it.url == item.url } },
                                            bookmark = library::setBookmarked, debrid = tracking.debrid,
                                            requestPlayback = ::quickPlay, requestResume = { resumeFromDetail(it) }, preference = preferredQuality, filter = settings.qualityFilter)
                                        Destination.Nuvio -> NuvioSettings(nuvio, nuvioRuntime, settings, catalog, repository::setTmdbKey)
                                        else -> SettingsScreen(settings, repository, catalog, clearHistory = history::clear,
                                            openVideo = { openLocal.launch(arrayOf("video/*")) },
                                            openCloudStream = { pick(Destination.CloudStream) },
                                            openStremio = { pick(Destination.Stremio) },
                                            openNuvio = { pick(Destination.Nuvio) },
                                            openAccounts = { pick(Destination.Accounts) },
                                            openPlayer = { pick(Destination.Player) },
                                            openMisc = { pick(Destination.Misc) },
                                            openCatalog = { pick(Destination.CatalogSettings) },
                                            openAiSettings = {
                                                studioSettingsReturn = Destination.Settings
                                                pick(Destination.AiSettings)
                                            },
                                            openParty = { pick(Destination.Party) },
                                            openHomeRows = { pick(Destination.HomeRows) },
                                            page = when (page) {
                                                Destination.Player -> SettingsPage.Player
                                                Destination.Accounts -> SettingsPage.Accounts
                                                Destination.Misc -> SettingsPage.Misc
                                                Destination.CatalogSettings -> SettingsPage.Catalog
                                                else -> SettingsPage.General
                                            },
                                            addonCatalogOptions = addonCatalogOptions,
                                            selectCatalog = { addon ->
                                                if (!addon.enabled) addons.setEnabled(addon, true)
                                                repository.setCatalogHomeSource(addon.streamOrigin)
                                            },
                                            installCatalog = { addons.installHomeCatalog(it, repository) },
                                            openNuvioAccount = { pick(Destination.NuvioAccount) },
                                            playPersonalMedia = { item, stream -> launchPlayback(PlaybackLaunch(item, stream, skipFindingScreen = true)) },
                                            openTmdbKeyOnEntry = openTmdbKeyOnEntry,
                                            consumeTmdbKeyRequest = { openTmdbKeyOnEntry = false },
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
        if (floatingBottomBar && !keyboardVisible) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                CompactNavigation(primary, navigationPage, floating = true, compact = { compactNav }, pick = pick)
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
            bookmark = { details, value ->
                val item = details.toMediaItem()
                val saved = if (catalogNuvioOnly) item.copy(syncData = item.syncData + ("nuvoraDiscovery" to "nuvio")) else item
                library.setBookmarked(if (catalogNuvioOnly && catalogAllSources) saved.asHomeCatalogTitle() else saved, value)
            },
            requestResume = { display, entry ->
                val episode = entry.catalogEpisodeSelection()
                if (!catalogNuvioOnly && (episode != null || display.kind == "movie")) {
                    openCatalogLinks(display, episode, entry.item.logoUrl, entry.position,
                        resumeHistory = entry.takeIf { settings.catalogOnlyHome })
                } else resumeFromDetail(entry, display.key, chooseSource = catalogNuvioOnly) {
                    if ((entry.episode != null || entry.item.playbackEpisode != null) && episode == null) null
                    else playTmdbTitle(display, episode, nuvioOnly = catalogNuvioOnly, allowOffline = !catalogNuvioOnly)
                }
            },
            requestPlayback = { display, episode, logo ->
                val linkKey = LinkPageKey(display.key, episode?.season?.number, episode?.episode?.number)
                val item = display.toMediaItem().copy(logoUrl = logo)
                if (catalogNuvioOnly) {
                    val request = item.copy(syncData = item.syncData + ("nuvoraDiscovery" to "nuvio"))
                    quickPlayFrom(request, detailReturnAction(), chooseSource = true, linkKey = linkKey) {
                        playTmdbTitle(display, episode, nuvioOnly = true)
                    }
                } else openCatalogLinks(display, episode, logo)
            },
            requestDownload = { display, episode ->
                val sources = catalogDownloadPage(display, episode)
                downloadSourceRequest = DownloadSourceRequest(sources.item.title) { publish ->
                    val key = LinkPageKey(display.key, episode?.season?.number, episode?.episode?.number)
                    linkSessions.cachedSources(key)?.let { cached -> publish(sources.item, cached.candidates) }
                    if (catalogNuvioOnly) {
                        playTmdbTitle(display, episode, downloadOnly = true, nuvioOnly = true, onDownloadSources = publish)
                            ?.let { publish(it.item, it.candidates) }
                    } else sources.sources(sources.episode).collect { publish(sources.item, it) }
                }
            },
            requestSeasonDownload = { display, episodes ->
                seasonDownloads.start(display.title, episodes) { queueCatalogEpisode(display, it, catalogNuvioOnly) }
            },
            providers = providerRefs,
            providerCatalog = providerCatalog,
            foreground = providerTitle == null && addonTitle == null && nuvioTitle == null && pendingPlayback == null && playing == null,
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
            title, providerCatalog, catalog, downloads, history, seasonDownloads,
            tmdbKey = settings.tmdbKey, tmdbLanguage = settings.exploreLanguage,
            preferredSeason = detailSeasons[title.key],
            selectSeason = { detailSeasons[title.key] = it },
            close = {
                routeState.removeState("detail:provider:${title.key}")
                providerTitle = null
                resumeEntry = null
            },
            initialEpisodeToken = resumeEntry?.resumeEpisodeToken,
            preference = quality, filter = settings.qualityFilter, audioLanguage = settings.audioLanguage, download = enqueue,
            requestPlayback = ::quickPlay, requestResume = { resumeFromDetail(it) }, bookmarked = bookmarks.any { it.url == title.url },
            bookmark = library::setBookmarked, refreshBookmarkCategory = library::refreshBookmarkCategory) { launch ->
            resumeEntry = null
            launchPlayback(launch)
        }
    } }
    addonTitle?.let { title -> routeState.SaveableStateProvider("detail:addon:${title.key}") {
        AddonExploreDetails(
            title, addons, catalog, downloads, history, seasonDownloads,
            preferredSeason = detailSeasons[title.key],
            selectSeason = { detailSeasons[title.key] = it },
            close = {
                routeState.removeState("detail:addon:${title.key}")
                addonTitle = null
                resumeEntry = null
            },
            initialEpisodeToken = resumeEntry?.resumeEpisodeToken,
            requestPlayback = { item, resolve -> quickPlayFrom(item, detailReturnAction(), chooseSource = true, resolve = resolve) },
            requestResume = { entry ->
                resumeFromDetail(entry, chooseSource = true) { playAddonTitle(title, entry) }
            }, preference = preferredQuality, filter = settings.qualityFilter,
            play = { launch ->
                resumeEntry = null
                launchPlayback(launch)
            }, download = enqueue, bookmarked = bookmarks.any { it.url == title.item.url },
            bookmark = library::setBookmarked,
            audioLanguage = settings.audioLanguage,
            catalogDownloadPage = if (title.item.isHomeCatalogTitle) ({ media, item, episode ->
                CatalogLinkPage(detailDiscovery, discoveryCache, item.discoveryTitle(), item, episode, existingMedia = media)
            }) else null,
            requestCatalogPlayback = if (title.item.isHomeCatalogTitle) ({ media, item, episode, resume ->
                openAddonCatalogLinks(media, item, episode, resume?.position,
                    resumeHistory = resume?.takeIf { settings.catalogOnlyHome })
            }) else null,
        )
    } }
    nuvioTitle?.let { (title, initialEpisode) -> routeState.SaveableStateProvider("detail:nuvio:${title.key}") {
        NuvioSourcesDialog(title, nuvio, nuvioRuntime, catalog, settings, downloads, history,
            initialEpisode, close = {
                routeState.removeState("detail:nuvio:${title.key}")
                nuvioTitle = null
                pendingSyncedProgress = null
            }, download = enqueue,
            requestResume = { entry ->
                resumeFromDetail(entry, title.key, chooseSource = true) {
                    resolveNuvioQuickPlay(title, nuvio, nuvioRuntime, catalog, settings, downloads, preferredQuality,
                        entry.catalogEpisodeSelection(), allowOffline = false)
                }
            }) { launch ->
            launchPlayback(launch)
            if (!television) nuvioTitle = null
        }
    } }

    seasonDownloads.visibleStatus?.let { SeasonDownloadProgress(it, seasonDownloads::close) }
    downloadSourceRequest?.let { request ->
        DownloadSourcePickerDialog(request, close = { downloadSourceRequest = null },
            quality = preferredQuality, filter = settings.qualityFilter, audioLanguage = settings.audioLanguage) { item, stream ->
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

    links?.let { linksOverlay(it) }
    if (keepTvDetailBehindPlayer) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val view = androidx.compose.ui.platform.LocalView.current
            SideEffect {
                val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                window?.setWindowAnimations(0)
            }
            Box(Modifier.fillMaxSize().background(Color.Black)) { playbackContent() }
        }
    }
}

internal val LocalFloatingNavEndSpace = compositionLocalOf { 0.dp }

@Composable
internal fun navigationEndPadding(base: Dp): Dp = base + LocalFloatingNavEndSpace.current

@Composable
private fun CompactNavigation(
    destinations: List<Destination>, page: Destination, floating: Boolean,
    compact: () -> Boolean = { false }, pick: (Destination) -> Unit,
) {
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val shape = RoundedCornerShape(if (floating) 28.dp else 0.dp)
    val positioning = if (floating) Modifier.padding(start = 18.dp, end = 18.dp, bottom = inset + 9.dp) else Modifier
    val bar = if (floating) {
        val scale by animateFloatAsState(
            if (compact()) .82f else 1f,
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "Floating navigation size",
        )
        Modifier.widthIn(max = 360.dp).graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(.5f, 1f)
        }
    } else Modifier
    Box(Modifier.fillMaxWidth().then(positioning), contentAlignment = Alignment.Center) {
        Surface(bar.fillMaxWidth(), shape = shape,
            color = if (floating) Color.Transparent else Color.Black,
            border = if (floating) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f)) else null,
            shadowElevation = 0.dp) {
            val colors = MaterialTheme.colorScheme
            val glass = remember(colors) { Brush.verticalGradient(listOf(colors.surfaceContainerHigh.copy(alpha = .91f),
                colors.surfaceContainer.copy(alpha = .86f))) }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val spacing = if (floating) 4.dp else 0.dp
            BoxWithConstraints(Modifier.then(if (floating) Modifier.fillMaxWidth().background(glass).padding(4.dp)
                else Modifier.widthIn(max = 356.dp).fillMaxWidth().padding(bottom = inset + 4.dp))
                .height(50.dp)) {
                val selectedIndex = destinations.indexOf(page)
                if (floating && selectedIndex >= 0) {
                    val position by animateFloatAsState(selectedIndex.toFloat(),
                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                        label = "Floating navigation selection")
                    val width = (maxWidth - spacing * (destinations.size - 1)).coerceAtLeast(0.dp) / destinations.size
                    Box(Modifier.offset { IntOffset(((width + spacing) * position).roundToPx(), 0) }
                        .width(width).fillMaxHeight()
                        .background(colors.secondaryContainer, RoundedCornerShape(22.dp)))
                }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                destinations.forEach { destination ->
                    val selected = destination == page
                    var focused by remember { mutableStateOf(false) }
                    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
                    val cell = RoundedCornerShape(if (floating) 22.dp else 14.dp)
                    val label = appStringResource(destination.label)
                    val color = MaterialTheme.colorScheme
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(cell)
                            .onFocusChanged { focused = it.isFocused }
                            .border(2.dp, if (focused && keyboard) color.onSurface else Color.Transparent, cell)
                            .selectable(selected, role = Role.Tab, onClick = { pick(destination) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        val tint = when {
                            selected && floating -> color.onSecondaryContainer
                            selected -> color.primary
                            else -> if (floating) color.onSurfaceVariant else Color.White.copy(alpha = .68f)
                        }
                        DestinationIcon(destination, label, tint, Modifier.size(24.dp))
                    }
                }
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
                if (remote && index == initial) {
                    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                    var initialized by remember { mutableStateOf(false) }
                    LaunchedEffect(currentFocus, windowFocused) {
                        if (windowFocused && !initialized) {
                            withFrameNanos { }
                            initialized = currentFocus.requestFocus()
                        }
                    }
                }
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
    }, confirmButton = { DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } },
        shape = RoundedCornerShape(24.dp))
}
