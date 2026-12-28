package com.devxrohan.nuvora

import kotlinx.coroutines.launch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal enum class SettingsPage { General, Player, Accounts, Misc, Catalog }

@Composable
internal fun SettingsScreen(
    settings: SettingsState,
    repository: SettingsRepository,
    artwork: TmdbService,
    clearHistory: () -> Unit,
    openVideo: () -> Unit,
    openCloudStream: () -> Unit,
    openStremio: () -> Unit,
    openNuvio: () -> Unit,
    openAccounts: () -> Unit,
    openPlayer: () -> Unit,
    openMisc: () -> Unit,
    openCatalog: () -> Unit,
    openAiSettings: () -> Unit,
    openParty: () -> Unit,
    openHomeRows: () -> Unit,
    page: SettingsPage = SettingsPage.General,
    addonCatalogOptions: List<InstalledAddon> = emptyList(),
    selectCatalog: suspend (InstalledAddon) -> Unit = {},
    installCatalog: suspend (String) -> Unit = {},
    openTmdbKeyOnEntry: Boolean = false,
    consumeTmdbKeyRequest: () -> Unit = {},
    accountsContent: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {},
    openNuvioAccount: () -> Unit = {},
    playPersonalMedia: (MediaItem, StreamResult) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val remote = usesTelevisionLayout()
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val cloudAccount = remember(context.applicationContext) { NuvioCloudAccount(context.applicationContext) }
    val accountRevision by NuvioCloudAccount.sessionChanges.collectAsState()
    val cloudEmail = remember(cloudAccount, accountRevision) { cloudAccount.email() }
    LaunchedEffect(page, openTmdbKeyOnEntry) {
        if (page == SettingsPage.Accounts && openTmdbKeyOnEntry) {
            sheet = "tmdb"
            consumeTmdbKeyRequest()
        }
    }
    var cacheBytes by remember(artwork, page) { mutableLongStateOf(0L) }
    var cacheRevision by remember { mutableIntStateOf(0) }
    var clearingCache by remember { mutableStateOf(false) }
    val cacheScope = rememberCoroutineScope()
    LaunchedEffect(artwork, page, cacheRevision) {
        cacheBytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            artwork.artworkCacheBytes().toLong() + AdaptivePlaybackEngine.cacheBytes(context) +
                runCatching { LocalPlaybackRelay.cacheBytes(context) }.getOrDefault(0L)
        }
    }
    var clearingHistory by rememberSaveable { mutableStateOf(false) }
    var keyInput by remember { mutableStateOf("") }
    var catalogInput by rememberSaveable { mutableStateOf("") }
    var confirmUnlimited by remember { mutableStateOf(false) }
    var catalogInstalling by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    val notices = LocalAppNotices.current
    val pickDownloadFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: SecurityException) { }
            repository.setDownloadDirectory(uri.toString())
        }
    }
    if (clearingHistory) AlertDialog(
        onDismissRequest = { clearingHistory = false },
        title = { Text(appStringResource(R.string.app_text_clear_watch_history)) },
        text = { Text(appStringResource(R.string.app_text_this_removes_continue_watching_and_saved_episode_progress_on_t)) },
        confirmButton = {
            DialogActionButton(onClick = {
                clearHistory()
                clearingHistory = false
            }) { ActionLabel(appStringResource(R.string.ui_clear_history)) }
        },
        dismissButton = { DialogActionButton(onClick = { clearingHistory = false }) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } },
    )
    val system = appStringResource(R.string.nuvora_system)
    val languages = remember { appLanguageOptions() }
    val selectedLanguage = settings.language?.let { resolveAppLanguage(it, emptyList()) }
    val visibleCatalogs = addonCatalogOptions.filter { it.streamOrigin !in settings.hiddenHomeCatalogs }
    val selectedCatalog = visibleCatalogs.firstOrNull { it.enabled && it.streamOrigin == settings.catalogHomeSource }
    val cinemeta = addonCatalogOptions.firstOrNull { it.manifest.text("id") == CinemetaManifestId }
    val tmdbKeyStatus = if (settings.tmdbKey.isNotBlank()) appStringResource(R.string.catalog_personal_key)
        else appStringResource(R.string.catalog_app_key)

    fun addCatalog(address: String, returnToCatalogs: Boolean = false) {
        if (catalogInstalling) return
        catalogInstalling = true
        catalogError = null
        cacheScope.launch {
            try {
                installCatalog(address)
                sheet = if (returnToCatalogs) "catalogHomeSource" else null
                notices.show(context.getString(R.string.catalog_added))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                catalogError = failure.message ?: context.getString(R.string.extension_link_install_failed)
            } finally {
                catalogInstalling = false
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = if (remote) 960.dp else 720.dp).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = navigationEndPadding(10.dp)),
            verticalArrangement = Arrangement.spacedBy(17.dp)) {
            if (page == SettingsPage.General) {
                item {
                    SettingsGroup("Home") {
                        SettingsTile("Customize Home rows", "Choose rows from catalogs and installed providers", openHomeRows)
                        HorizontalDivider()
                        SettingsTile("Watch Party", "Join a room and watch together", openParty)
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.catalog_settings_title),
                            appStringResource(R.string.catalog_settings_description), openCatalog)
                        HorizontalDivider()
                        SettingsTile("Misc", "Continue Watching artwork and smart downloads", openMisc)
                        HorizontalDivider()
                        SettingsTile("AI Studio settings", "AI provider, model and personalization", openAiSettings)
                    }
                    Spacer(Modifier.height(16.dp))
                    SettingsGroup(appStringResource(R.string.nuvora_general)) {
                        SettingsTile(appStringResource(R.string.nuvora_language),
                            languages.firstOrNull { it.first == selectedLanguage }?.second ?: system) { sheet = "language" }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.nuvora_color_theme), appStringResource(settings.colorTheme.label)) {
                            sheet = "colorTheme"
                        }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.nuvora_defaulthomescreen), appStringResource(settings.startScreen.label)) {
                            sheet = "startScreen"
                        }
                        HorizontalDivider()
                        SettingsSwitchRow("For You", settings.personalizedHome, repository::setPersonalizedHome,
                            "Show recommendations from your viewing history and watchlist on the catalog Home screen.")
                        HorizontalDivider()
                        SettingsSwitchRow(appStringResource(R.string.nuvora_recordwatchhistory), settings.recordHistory, repository::setRecordHistory,
                            "Save playback progress and show unfinished titles in Continue Watching.")
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.ui_app_layout), appStringResource(settings.browseLayout.labelResource)) { sheet = "browseLayout" }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.nuvora_titleposition),
                            appStringResource(settings.titlePosition.label)) { sheet = "titlePosition" }
                        HorizontalDivider()
                        if (remote) {
                            SettingsTile(appStringResource(R.string.ui_tv_overscan),
                                appStringResource(R.string.ui_tv_overscan_value, settings.tvOverscanDp)) {
                                sheet = "tvOverscan"
                            }
                            HorizontalDivider()
                            SettingsSwitchRow(appStringResource(R.string.app_text_full_screen_browsing), settings.televisionFullscreen,
                                repository::setTelevisionFullscreen, appStringResource(R.string.app_text_hide_system_bars_while_browsing_on_tv))
                            HorizontalDivider()
                        } else if (!isTelevision(context)) {
                            SettingsSwitchRow(appStringResource(R.string.app_text_full_screen_browsing), settings.mobileFullscreen,
                                repository::setMobileFullscreen, appStringResource(R.string.mobile_full_screen_description))
                            HorizontalDivider()
                        }
                        SettingsTile(appStringResource(R.string.ui_clear_history), appStringResource(R.string.app_text_remove_saved_playback_progress)) { clearingHistory = true }
                    }
                }
                item {
                    SettingsGroup(appStringResource(R.string.nuvora_appdata)) {
                        SettingsTile("Cache limits", "Image, video, temporary files and update APKs") { sheet = "cacheStorage" }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.app_text_clear_image_and_video_cache), android.text.format.Formatter.formatShortFileSize(context, cacheBytes.toLong())) {
                            sheet = "clearArtwork"
                        }
                    }
                }
                item {
                    SettingsGroup(appStringResource(R.string.nuvora_extensions)) {
                        SettingsTile(appStringResource(R.string.nuvora_cloudstream_extensions),
                            appStringResource(R.string.app_text_manage_cloudstream_repositories_and_plugins), openCloudStream)
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.nuvora_nuvio_plugins), appStringResource(R.string.app_text_manage_nuvio_scrapers), openNuvio)
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.nuvora_stremio_addons),
                            appStringResource(R.string.app_text_manage_and_browse_installed_add_ons), openStremio)
                    }
                }
                item {
                    SettingsGroup(appStringResource(R.string.nuvora_player)) {
                        SettingsTile(appStringResource(R.string.nuvora_player), appStringResource(R.string.app_text_gestures_decoding_quality), openPlayer)
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.app_text_accounts_network_downloads), appStringResource(R.string.app_text_subtitles_tracking_network_downloads), openAccounts)
                    }
                }
            }
            if (page == SettingsPage.Accounts) {
                accountsContent()
                item {
                    SettingsGroup(appStringResource(R.string.app_text_network_downloads)) {
                        SettingsSwitchRow(appStringResource(R.string.ui_automatic_plugin_updates), settings.autoUpdateExtensions, repository::setAutoUpdateExtensions,
                            "Check installed extensions for updates when you open the app.")
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.ui_dns_pref), if (settings.dns.enabled) settings.dns.provider.label else "Use Android DNS") {
                            sheet = "dns"
                        }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.ui_download_path_pref), displayDownloadDirectory(context, settings.downloadDirectory)) {
                            sheet = "downloadDirectory"
                        }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.app_text_concurrent_downloads), settings.downloadConcurrency.toString()) { sheet = "downloadConcurrency" }
                        HorizontalDivider()
                        SettingsSwitchRow(appStringResource(R.string.app_text_unmetered_downloads_only), settings.downloadsUnmeteredOnly, repository::setDownloadsUnmeteredOnly,
                            appStringResource(R.string.app_text_applies_to_new_and_rescheduled_downloads))
                        HorizontalDivider()
                        SettingsTile(
                            appStringResource(R.string.app_text_download_connections),
                            if (settings.downloadChunks <= 1) "Single connection" else "${settings.downloadChunks} parallel segments",
                        ) { sheet = "downloadChunks" }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.app_text_tmdb_api_key), when {
                            settings.tmdbKey.isNotBlank() -> "Configured"
                            hasTmdbCatalog(settings.tmdbKey) -> "Using the Nuvora catalog endpoint"
                            else -> "Configure a catalog key"
                        }) {
                            sheet = "tmdb"
                        }
                    }
                }
            }
            if (page == SettingsPage.Accounts) item {
                SettingsGroup("Cloud account") {
                    SettingsTile("Nuvio account", cloudEmail ?: "Sign in or create an account", openNuvioAccount)
                }
                SettingsGroup("Media servers") { PersonalMediaServerTile(playPersonalMedia) }
            }
            if (page == SettingsPage.Catalog) item {
                SettingsGroup(appStringResource(R.string.catalog_playback_options)) {
                    SettingsTile(appStringResource(R.string.catalog_home_source), selectedCatalog?.name ?: "TMDB") {
                        catalogError = null
                        sheet = "catalogHomeSource"
                    }
                    HorizontalDivider()
                    SettingsSwitchRow(appStringResource(R.string.settings_catalog_only_home) + " (" + appStringResource(R.string.feature_beta) + ")", settings.catalogOnlyHome,
                        repository::setCatalogOnlyHome, appStringResource(R.string.settings_catalog_only_home_description))
                    HorizontalDivider()
                    SettingsSwitchRow(appStringResource(R.string.hide_catalog_link_page), settings.hideCatalogLinkPage,
                        repository::setHideCatalogLinkPage, appStringResource(R.string.hide_catalog_link_page_description))
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.catalog_source_limit),
                        if (settings.catalogSourceLimit == 0) appStringResource(R.string.catalog_no_limit_warning)
                        else appStringResource(R.string.catalog_source_limit_summary, settings.catalogSourceLimit)) {
                        sheet = "catalogSourceLimit"
                    }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.catalog_source_priority),
                        if (settings.catalogSourcePriority == CatalogSourcePriority.Balanced)
                            appStringResource(R.string.catalog_priority_balanced) else settings.catalogSourcePriority.name) {
                        sheet = "catalogSourcePriority"
                    }
                }
            }
            if (page == SettingsPage.Misc) item {
                SettingsGroup("Misc") {
                    SettingsSwitchRow("Use title posters in Continue Watching", settings.continueWatchingCover,
                        repository::setContinueWatchingCover, "Use wide title artwork from TMDB when available")
                    HorizontalDivider()
                    SettingsSwitchRow("Smart downloads", settings.smartDownloads, repository::setSmartDownloads,
                        "Download the next episode on an unmetered connection")
                    HorizontalDivider()
                    SettingsSwitchRow("Show quality badges", settings.showCatalogQuality, repository::setShowCatalogQuality,
                        "Show HD, 4K, CAM and other labels when the provider supplies quality")
                    HorizontalDivider()
                    SettingsSwitchRow(appStringResource(R.string.filter_explicit_content),
                        settings.filterExplicitContent, repository::setFilterExplicitContent,
                        appStringResource(R.string.filter_explicit_content_description))
                    HorizontalDivider()
                    SettingsSwitchRow("Floating navigation bar", settings.floatingNavigation == true, repository::setFloatingNavigation,
                        "Show the bottom bar or TV side rail as a floating panel.")
                }
            }
            if (page == SettingsPage.Player) item {
                SettingsGroup(appStringResource(R.string.nuvora_player)) {
                    SettingsSwitchRow("Match display refresh rate", settings.matchFrameRate, repository::setMatchFrameRate,
                        "Use a compatible display mode during playback")
                    HorizontalDivider()
                    SettingsSwitchRow("Subtitles on rewind", settings.rewindSubtitles, repository::setRewindSubtitles,
                        "Temporarily show embedded subtitles after seeking backward")
                    HorizontalDivider()
                    SettingsSwitchRow("Automatic subtitle alignment", settings.autoSubtitleSync, repository::setAutoSubtitleSync, "Align external subtitles with matching embedded text in downloaded videos")
                    HorizontalDivider()
                    val externalPlayer = ExternalPlayer.fromId(settings.preferredPlayerId)
                    val playerLabel = externalPlayer?.label ?: settings.preferredPlayerId ?: "Built-in player (VLC)"
                    SettingsTile(appStringResource(R.string.app_text_default_player), playerLabel) { sheet = "defaultPlayer" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.ui_open_local_video), appStringResource(R.string.app_text_play_a_file_saved_on_this_device), openVideo)
                    HorizontalDivider()
                    if (!remote) {
                        SettingsTile(appStringResource(R.string.app_text_left_gesture), settings.leftGesture.displayLabel()) { sheet = "leftGesture" }
                        HorizontalDivider()
                        SettingsTile(appStringResource(R.string.app_text_right_gesture), settings.rightGesture.displayLabel()) { sheet = "rightGesture" }
                        HorizontalDivider()
                        SettingsSwitchRow(appStringResource(R.string.app_text_double_tap_to_seek), settings.doubleTap, repository::setDoubleTap,
                            "Double-tap the left or right side of the video to jump backward or forward.")
                        HorizontalDivider()
                        SettingsSwitchRow(appStringResource(R.string.ui_swipe_to_seek_settings), settings.swipeSeek, repository::setSwipeSeek,
                            "Swipe left or right across the video to change your playback position.")
                        HorizontalDivider()
                    }
                    SettingsTile(appStringResource(R.string.app_text_seek_duration), appStringResource(R.string.ui_seconds_count, settings.seekSeconds)) { sheet = "seekDuration" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_network_buffer), settings.bufferOverrideMb?.let { "$it MB" } ?: "Auto") { sheet = "networkBuffer" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_default_resize_mode), settings.resizeMode.displayLabel()) { sheet = "resizeMode" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_audio_language),
                        playerLanguages.firstOrNull { it.first == settings.audioLanguage }?.second ?: "Auto") { sheet = "audioLanguage" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_subtitles_by_default), appStringResource(if (settings.subtitlesOff) R.string.ui_action_off else R.string.ui_action_auto)) { sheet = "subtitleDefault" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_video_decoding), settings.videoDecoding.displayLabel()) { sheet = "videoDecoding" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_audio_decoding), settings.audioDecoding.displayLabel()) { sheet = "audioDecoding" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_maximum_volume), if (settings.maxVolumePercent == 100) "100% (no boost)"
                        else "${settings.maxVolumePercent}%") { sheet = "maxVolume" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.ui_watch_quality_pref), settings.wifiQuality.label) { sheet = "wifiQuality" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.ui_watch_quality_pref_data), settings.mobileQuality.label) { sheet = "mobileQuality" }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_quality_filter_mode), settings.qualityFilter.displayLabel()) { sheet = "qualityFilter" }
                    HorizontalDivider()
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.ui_player_subtitles_settings), appStringResource(R.string.app_text_text_background_and_encoding)) { sheet = "subtitleAppearance" }
                }
            }
            if (page == SettingsPage.Accounts) item {
                SettingsGroup(appStringResource(R.string.app_text_subtitles_skip_segments)) {
                    SettingsSwitchRow("IntroDB", settings.introDb, repository::setIntroDb,
                        appStringResource(R.string.app_text_show_skip_intro_skip_recap_and_skip_credits_when_available))
                    HorizontalDivider()
                    SettingsTile("AnimeSkip", if (settings.animeSkipClient.isBlank()) "Off" else "Client ID set") {
                        keyInput = settings.animeSkipClient
                        sheet = "animeSkip"
                    }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_opensubtitles_api_key), if (settings.effectiveOpenSubtitlesKey.isBlank()) "Direct API only · Stremio add-on needs no key" else "Configured for direct API") {
                        keyInput = settings.openSubtitlesKey
                        sheet = "openSubtitlesKey"
                    }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_subdl_api_key), if (settings.subdlKey.isBlank()) "Optional" else "Configured") {
                        keyInput = settings.subdlKey
                        sheet = "subdlKey"
                    }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.app_text_subsource_api_key), if (settings.subsourceKey.isBlank()) "Keyless / optional" else "Configured") {
                        keyInput = settings.subsourceKey
                        sheet = "subsourceKey"
                    }
                }
            }
            if (page == SettingsPage.General) item {
                SettingsGroup(appStringResource(R.string.nuvora_about)) {
                    SettingsTile(appStringResource(R.string.community_translate_nuvora), "") {
                        if (!openTranslationIssue(context)) sheet = "translationHelp"
                    }
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.update_check), appStringResource(R.string.app_text_check_the_release_feed)) { sheet = "appUpdate" }
                    HorizontalDivider()
                    SettingsSwitchRow(appStringResource(R.string.update_notify_automatically), settings.notifyAppUpdates,
                        repository::setNotifyAppUpdates, "Check for a new Nuvora version when you open the app and show an update prompt if available.")
                    HorizontalDivider()
                    SettingsTile(appStringResource(R.string.update_notifications_settings), "") {
                        try {
                            context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                        } catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(context, R.string.update_notification_settings_unavailable,
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    HorizontalDivider()
                    val version = remember(context) {
                        runCatching {
                            val info = context.packageManager.getPackageInfo(context.packageName, 0)
                            val name = info.versionName ?: return@runCatching null
                            val build = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)
                            "$name +$build"
                        }.getOrNull()
                    }
                    ListItem(headlineContent = { Text(appStringResource(R.string.ui_extension_version)) },
                        supportingContent = { Text(version ?: "Unknown") })
                }
            }
        }
    }
    if (confirmUnlimited) AlertDialog(onDismissRequest = { confirmUnlimited = false },
            title = { Text(appStringResource(R.string.catalog_no_limit)) },
            text = { Text(appStringResource(R.string.catalog_no_limit_warning)) },
            confirmButton = { DialogActionButton(onClick = { repository.setCatalogSourceLimit(0); confirmUnlimited = false }) {
                ActionLabel(appStringResource(R.string.catalog_enable_no_limit))
            } }, dismissButton = { DialogActionButton(onClick = { confirmUnlimited = false }) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } })

    fun close() { sheet = null }
    when (sheet) {
        "catalogSourceLimit" -> ChoiceDialog(appStringResource(R.string.catalog_source_limit),
            listOf(100, 150, 200, 250, 300, 400, 0).map {
                it.toString() to if (it == 0) appStringResource(R.string.catalog_no_limit) else it.toString()
            },
            settings.catalogSourceLimit.toString(), close = ::close,
            pick = { selected ->
                if (selected == "0") confirmUnlimited = true
                else repository.setCatalogSourceLimit(selected.toInt())
            })
        "catalogSourcePriority" -> ChoiceDialog(appStringResource(R.string.catalog_source_priority),
            CatalogSourcePriority.entries.map { priority -> priority.name to
                if (priority == CatalogSourcePriority.Balanced) appStringResource(R.string.catalog_priority_balanced) else priority.name },
            settings.catalogSourcePriority.name, close = ::close,
            pick = { repository.setCatalogSourcePriority(CatalogSourcePriority.valueOf(it)) })
        "colorTheme" -> NuvoraColorThemeDialog(settings.colorTheme, close = ::close) { theme ->
            repository.setColorTheme(theme)
            close()
        }
        "translationHelp" -> TranslationHelpDialog(::close)
        "catalogHomeSource" -> CatalogSettingsDialog(
            catalogs = visibleCatalogs, cinemeta = cinemeta, selected = selectedCatalog?.streamOrigin,
            tmdbKeyStatus = tmdbKeyStatus, busy = catalogInstalling, error = catalogError, close = ::close,
            selectTmdb = { repository.setCatalogHomeSource("tmdb"); close() },
            editTmdbKey = { sheet = "catalogTmdbKey" },
            select = { addon ->
                cacheScope.launch { selectCatalog(addon); close() }
            },
            remove = { repository.hideHomeCatalog(it.streamOrigin) },
            downloadCinemeta = { addCatalog(CinemetaManifestUrl, returnToCatalogs = true) },
            restoreCinemeta = { addon -> cacheScope.launch { selectCatalog(addon) } },
            add = {
                catalogInput = ""
                catalogError = null
                sheet = "addCatalog"
            },
        )
        "catalogTmdbKey" -> TmdbKeyDialog(settings.tmdbKey, artwork, { sheet = "catalogHomeSource" }, repository::setTmdbKey)
        "addCatalog" -> RepositoryInputDialog(
            appStringResource(R.string.catalog_add),
            appStringResource(R.string.app_text_manifest_url),
            catalogInput, { catalogInput = it; catalogError = null }, ::close,
            busy = catalogInstalling, error = catalogError,
        ) { address -> addCatalog(address, returnToCatalogs = true) }
        "titlePosition" -> ChoiceDialog(
            appStringResource(R.string.nuvora_titleposition),
            CatalogTitlePlacement.entries.map { it.id to appStringResource(it.label) },
            settings.titlePosition.id, ::close,
        ) { id -> CatalogTitlePlacement.entries.firstOrNull { it.id == id }?.let(repository::setTitlePosition) }
        "tvOverscan" -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(appStringResource(R.string.ui_tv_overscan)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(appStringResource(R.string.ui_tv_overscan_hint))
                    val value = settings.tvOverscanDp
                    PlayerStepperRow(
                        appStringResource(R.string.ui_tv_overscan),
                        appStringResource(R.string.ui_tv_overscan_value, value),
                        decrease = { repository.setTvOverscanDp(value - 1) }.takeIf { value > 0 },
                        increase = { repository.setTvOverscanDp(value + 1) }.takeIf { value < 100 },
                        reset = { repository.setTvOverscanDp(0) },
                        decreaseCoarse = { repository.setTvOverscanDp(value - 5) }.takeIf { value > 0 },
                        increaseCoarse = { repository.setTvOverscanDp(value + 5) }.takeIf { value < 100 },
                    )
                }
            },
            confirmButton = {
                DialogActionButton(onClick = ::close) {
                    ActionLabel(appStringResource(R.string.nuvora_close))
                }
            },
        )
        "browseLayout" -> ChoiceDialog(appStringResource(R.string.ui_app_layout), BrowseLayout.entries.map { it.name to appStringResource(it.labelResource) },
            settings.browseLayout.name, ::close) { repository.setBrowseLayout(BrowseLayout.valueOf(it)) }
        "appUpdate" -> AppUpdateDialog(AppUpdates.repository, close = ::close)
        "cacheStorage" -> CacheStorageDialog(close = ::close, openUpdates = { sheet = "appUpdate" })
        "dns" -> DnsSettingsDialog(settings.dns, ::close, repository::setDns)
        "clearArtwork" -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(appStringResource(R.string.app_text_clear_image_and_video_cache)) },
            text = { Text(appStringResource(R.string.app_text_cached_artwork_and_playback_data_will_be_cleared_saved_downloa)) },
            confirmButton = {
                DialogActionButton(enabled = !clearingCache, onClick = {
                    clearingCache = true
                    cacheScope.launch {
                        try {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                artwork.clearArtworkCache()
                                AdaptivePlaybackEngine.clearVideoCache(context)
                                runCatching { LocalPlaybackRelay.clearVideoCache(context) }
                            }
                        } finally {
                            clearingCache = false
                            cacheRevision++
                            close()
                        }
                    }
                }) { ActionLabel(appStringResource(R.string.app_text_clear_cache)) }
            },
            dismissButton = { DialogActionButton(onClick = ::close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } },
        )
        "downloadDirectory" -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(appStringResource(R.string.ui_download_path_pref)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(displayDownloadDirectory(context, settings.downloadDirectory))
                    Text(
                        appStringResource(R.string.app_text_new_downloads_will_be_exported_to_nuvora_inside_the_selected_),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ActionFlow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = { pickDownloadFolder.launch(null) }) {
                            ActionLabel(appStringResource(R.string.app_text_choose_folder))
                        }
                        if (settings.downloadDirectory != null) {
                            DialogActionButton(onClick = { repository.setDownloadDirectory(null) }) {
                                ActionLabel(appStringResource(R.string.app_text_reset_to_default))
                            }
                        }
                    }
                }
            },
            confirmButton = { DialogActionButton(onClick = ::close) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
        )
        "downloadConcurrency" -> ChoiceDialog(appStringResource(R.string.app_text_concurrent_downloads), (1..10).map { it.toString() to it.toString() },
            settings.downloadConcurrency.toString(), close = { sheet = null }) { repository.setDownloadConcurrency(it.toInt()) }
        "downloadChunks" -> ChoiceDialog(
            appStringResource(R.string.app_text_download_connections),
            (1..8).map {
                it.toString() to if (it == 1) "Single connection (Off)" else "$it parallel segments"
            },
            settings.downloadChunks.toString(),
            close = { sheet = null },
        ) { repository.setDownloadChunks(it.toInt()) }
        "language" -> ChoiceDialog(appStringResource(R.string.nuvora_language),
            listOf("" to system) + languages, selectedLanguage.orEmpty(), ::close) {
            repository.setLanguage(it.ifEmpty { null })
        }
        "startScreen" -> {
            val choices = StartScreen.choices.map { it.route to appStringResource(it.label) }
            ChoiceDialog(appStringResource(R.string.nuvora_defaulthomescreen), choices, settings.startScreen.route, ::close) { route ->
                StartScreen.choices.firstOrNull { it.route == route }?.let(repository::setStartScreen)
            }
        }
        "wifiQuality", "mobileQuality" -> {
            val wifi = sheet == "wifiQuality"
            val chosen = if (wifi) settings.wifiQuality else settings.mobileQuality
            ChoiceDialog(appStringResource(if (wifi) R.string.ui_watch_quality_pref else R.string.ui_watch_quality_pref_data),
                QualityPreference.entries.map { it.name to it.label }, chosen.name, ::close) { value ->
                val quality = QualityPreference.valueOf(value)
                if (wifi) repository.setWifiQuality(quality) else repository.setMobileQuality(quality)
            }
        }
        "qualityFilter" -> ChoiceDialog(appStringResource(R.string.app_text_quality_filter_mode),
            QualityFilterMode.entries.map { it.name to it.displayLabel() }, settings.qualityFilter.name, ::close) {
            repository.setQualityFilter(QualityFilterMode.valueOf(it))
        }
        "videoDecoding" -> ChoiceDialog(appStringResource(R.string.app_text_video_decoding), DecoderMode.entries.map { it.name to it.displayLabel() },
            settings.videoDecoding.name, ::close) { repository.setVideoDecoding(DecoderMode.valueOf(it)) }
        "audioDecoding" -> ChoiceDialog(appStringResource(R.string.app_text_audio_decoding), DecoderMode.entries.map { it.name to it.displayLabel() },
            settings.audioDecoding.name, ::close) { repository.setAudioDecoding(DecoderMode.valueOf(it)) }
        "resizeMode" -> ChoiceDialog(appStringResource(R.string.app_text_default_resize_mode), ResizeMode.entries.map { it.name to it.displayLabel() },
            settings.resizeMode.name, ::close) { repository.setResizeMode(ResizeMode.valueOf(it)) }
        "networkBuffer" -> ChoiceDialog(appStringResource(R.string.app_text_network_buffer),
            listOf("" to "Auto") + networkBufferChoicesMb.map { it.toString() to "$it MB" },
            settings.bufferOverrideMb?.toString().orEmpty(), ::close) { repository.setBufferOverrideMb(it.toIntOrNull()) }
        "audioLanguage" -> ChoiceDialog(appStringResource(R.string.app_text_audio_language), listOf("" to "Auto") + playerLanguages,
            settings.audioLanguage, ::close, repository::setAudioLanguage)
        "subtitleDefault" -> ChoiceDialog(appStringResource(R.string.app_text_subtitles_by_default), listOf("auto" to appStringResource(R.string.ui_action_auto), "off" to appStringResource(R.string.ui_action_off)),
            if (settings.subtitlesOff) "off" else "auto", ::close) { repository.setSubtitlesOff(it == "off") }
        "leftGesture", "rightGesture" -> {
            val left = sheet == "leftGesture"
            val gesture = if (left) settings.leftGesture else settings.rightGesture
            ChoiceDialog(appStringResource(if (left) R.string.app_text_left_gesture else R.string.app_text_right_gesture),
                PlayerGesture.entries.map { it.name to it.displayLabel() },
                gesture.name, ::close) { repository.setGesture(left, PlayerGesture.valueOf(it)) }
        }
        "defaultPlayer" -> ChoiceDialog(
            title = appStringResource(R.string.app_text_default_player),
            choices = listOf("" to "Built-in player (VLC)") +
                ExternalPlayer.entries.filterNot { it == ExternalPlayer.Vlc }.map { it.id to it.label },
            selected = settings.preferredPlayerId.orEmpty(),
            close = ::close,
        ) { repository.setPreferredPlayer(ExternalPlayer.fromId(it)) }
        "subtitleAppearance" -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(appStringResource(R.string.ui_player_subtitles_settings)) },
            text = { SubtitleStylePanel(settings, repository, Modifier.heightIn(max = 420.dp), preview = true) },
            confirmButton = { DialogActionButton(onClick = ::close) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
        )
        "maxVolume" -> {
            var maximum by rememberSaveable { mutableIntStateOf(settings.maxVolumePercent) }
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text(appStringResource(R.string.app_text_maximum_volume)) },
                text = {
                    Column {
                        Text("$maximum%", style = MaterialTheme.typography.headlineSmall)
                        Slider(
                            value = maximum.toFloat(),
                            onValueChange = { maximum = it.roundToInt() },
                            valueRange = 100f..200f,
                            steps = 9,
                        )
                        Text(appStringResource(R.string.app_text_above_100_vlc_amplifies_the_audio_boost_can_distort_some_recor),
                            style = MaterialTheme.typography.bodySmall)
                    }
                },
                dismissButton = { DialogActionButton(onClick = ::close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } },
                confirmButton = {
                    Button(modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp), onClick = {
                        repository.setMaxVolumePercent(maximum)
                        close()
                    }) { ActionLabel(appStringResource(R.string.nuvora_save)) }
                },
            )
        }
        "seekDuration" -> ChoiceDialog(appStringResource(R.string.app_text_seek_duration), listOf(5, 10, 15, 20, 30, 60, 120).map { it.toString() to appStringResource(R.string.ui_seconds_count, it) },
            settings.seekSeconds.toString(), ::close) { repository.setSeekSeconds(it.toInt()) }
        "tmdb" -> TmdbKeyDialog(settings.tmdbKey, artwork, ::close, repository::setTmdbKey)
        "animeSkip", "openSubtitlesKey", "subdlKey", "subsourceKey" -> AlertDialog(onDismissRequest = ::close,
            title = {
                Text(when (sheet) {
                    "animeSkip" -> "AnimeSkip · " + appStringResource(R.string.app_text_client_id)
                    "openSubtitlesKey" -> appStringResource(R.string.app_text_opensubtitles_api_key)
                    "subdlKey" -> appStringResource(R.string.app_text_subdl_api_key)
                    "subsourceKey" -> appStringResource(R.string.app_text_subsource_api_key)
                    else -> error("Unknown settings key")
                })
            }, text = {
            AppTextField(keyInput, { keyInput = it }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        }, confirmButton = {
            DialogActionButton(onClick = {
                when (sheet) {
                    "animeSkip" -> repository.setAnimeSkipClient(keyInput)
                    "openSubtitlesKey" -> repository.setOpenSubtitlesKey(keyInput)
                    "subdlKey" -> repository.setSubdlKey(keyInput)
                    "subsourceKey" -> repository.setSubsourceKey(keyInput)
                }
                close()
            }) { ActionLabel(appStringResource(R.string.nuvora_save)) }
        }, dismissButton = { DialogActionButton(onClick = ::close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } })
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        SettingsGroupHeading(title)
        val colors = MaterialTheme.colorScheme
        val remote = usesTelevisionLayout()
        val groupColor = if (remote) colors.surfaceContainerLow else colors.surfaceContainer
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(if (remote) 12.dp else 20.dp), color = groupColor) {
            MaterialTheme(colorScheme = colors.copy(surface = groupColor)) { Column(content = content) }
        }
    }
}

@Composable
internal fun SettingsGroupHeading(title: String) {
    Text(appTranslatedText(title), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SettingsTile(title: String, value: String, open: () -> Unit) =
    SettingsActionTile(title, value, open = open)

@Composable
internal fun SettingsActionTile(
    title: String, value: String, enabled: Boolean = true, open: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val remote = usesTelevisionLayout()
    ListItem(
        headlineContent = { Text(appTranslatedText(title), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        supportingContent = value.takeIf(String::isNotBlank)?.let { {
            ExpandableSettingsDescription(appTranslatedText(it), enabled)
        } },
        trailingContent = trailing ?: {
            Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_action_next), null,
                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.fillMaxWidth().heightIn(min = if (remote) 68.dp else 64.dp).tvFocusHighlight(RoundedCornerShape(12.dp), verticalInset = 2.dp, horizontalInset = 2.dp)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = open),
    )
}

@Composable
internal fun SettingsSwitchRow(title: String, checked: Boolean, change: (Boolean) -> Unit, description: String? = null, enabled: Boolean = true) {
    val remote = usesTelevisionLayout()
    ListItem(
        headlineContent = { Text(appTranslatedText(title), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        supportingContent = description?.let { { ExpandableSettingsDescription(appTranslatedText(it), enabled) } },
        modifier = if (remote) Modifier.fillMaxWidth().heightIn(min = 68.dp).tvFocusHighlight(RoundedCornerShape(12.dp), verticalInset = 2.dp, horizontalInset = 2.dp)
            .toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = change) else Modifier,
        trailingContent = { Switch(checked, onCheckedChange = if (remote) null else change, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
    )
}

private fun displayDownloadDirectory(context: Context, rawUri: String?): String {
    if (rawUri.isNullOrBlank()) return "App storage (Default)"
    return runCatching {
        val uri = Uri.parse(rawUri)
        val docId = if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri) else uri.lastPathSegment
        docId?.substringAfter(':', docId)?.takeIf(String::isNotBlank) ?: rawUri
    }.getOrDefault(rawUri)
}


@Composable
private fun CatalogSettingsDialog(
    catalogs: List<InstalledAddon>,
    cinemeta: InstalledAddon?,
    selected: String?,
    tmdbKeyStatus: String,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    selectTmdb: () -> Unit,
    editTmdbKey: () -> Unit,
    select: (InstalledAddon) -> Unit,
    remove: (InstalledAddon) -> Unit,
    downloadCinemeta: () -> Unit,
    restoreCinemeta: (InstalledAddon) -> Unit,
    add: () -> Unit,
) {
    val remote = usesTelevisionLayout()
    val focus = remember { FocusRequester() }
    val initialIndex = (catalogs.indexOfFirst { it.streamOrigin == selected } + 1).coerceAtLeast(0)
    val list = androidx.compose.foundation.lazy.rememberLazyListState(if (remote) initialIndex else 0)
    val cinemetaVisible = cinemeta != null && catalogs.any { it.streamOrigin == cinemeta.streamOrigin }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(appStringResource(R.string.catalog_home_source)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyColumn(Modifier.heightIn(max = 310.dp), state = list) {
                    item(key = "tmdb") {
                        CatalogSettingsRow("TMDB", tmdbKeyStatus, selected == null, !busy,
                            if (initialIndex == 0 && remote) Modifier.focusRequester(focus) else Modifier, selectTmdb,
                        ) {
                            ManagerIcon(R.drawable.ic_nav_settings, appStringResource(R.string.app_text_tmdb_api_key), !busy, editTmdbKey)
                        }
                    }
                    items(catalogs.size, key = { catalogs[it].streamOrigin }) { index ->
                        val addon = catalogs[index]
                        val isCinemeta = addon.manifest.text("id") == CinemetaManifestId
                        CatalogSettingsRow(addon.name, appStringResource(R.string.catalog_downloaded).takeIf { isCinemeta },
                            addon.streamOrigin == selected, !busy,
                            if (index + 1 == initialIndex && remote) Modifier.focusRequester(focus) else Modifier,
                            { select(addon) },
                        ) {
                            ManagerIcon(R.drawable.ic_action_trash,
                                appStringResource(R.string.catalog_remove_named, addon.name), !busy) { remove(addon) }
                        }
                    }
                    if (!cinemetaVisible) item(key = "cinemeta-preset") {
                        val description = appStringResource(
                            if (cinemeta == null) R.string.catalog_download_cinemeta else R.string.catalog_restore_cinemeta,
                        )
                        val action = { if (cinemeta == null) downloadCinemeta() else restoreCinemeta(cinemeta) }
                        val hint = if (cinemeta == null) R.string.catalog_available_to_download else R.string.catalog_downloaded
                        CatalogSettingsRow(
                            "Cinemeta", appStringResource(hint), selected = false, enabled = !busy,
                            modifier = Modifier, showRadio = false, select = action,
                        ) {
                            val icon = if (cinemeta == null) R.drawable.ic_action_download else R.drawable.ic_action_plus
                            ManagerIcon(icon, description, !busy, action)
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { DialogActionButton(onClick = add, enabled = !busy) { ActionLabel(appStringResource(R.string.catalog_add)) } },
        dismissButton = { DialogActionButton(onClick = close, enabled = !busy) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
    )
    LaunchedEffect(remote, initialIndex, busy, catalogs.size) {
        if (remote && !busy) {
            list.scrollToItem(initialIndex)
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
}

@Composable
private fun CatalogSettingsRow(
    name: String,
    description: String?,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    select: () -> Unit,
    showRadio: Boolean = true,
    action: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier.weight(1f).heightIn(min = 58.dp)
                .tvFocusHighlight(MaterialTheme.shapes.small)
                .then(if (showRadio) Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = select)
                    else Modifier.clickable(enabled = enabled, onClick = select))
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showRadio) RadioButton(selected = selected, onClick = null, enabled = enabled)
            else Spacer(Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
                Text(name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (description != null) Text(description, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        action()
    }
}
