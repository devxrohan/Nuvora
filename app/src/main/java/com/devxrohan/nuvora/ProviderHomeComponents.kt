package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.absoluteValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class CatalogHeroSlide(
    val title: String,
    val backdrop: String?,
    val metadata: List<String>,
    val logo: String? = null,
    val artworkHeaders: Map<String, String> = emptyMap(),
)

internal data class HeroActions<T>(
    val open: (T) -> Unit,
    val play: (T) -> Unit,
    val isSaved: (T) -> Boolean,
    val toggleSaved: (T) -> Unit,
) {
    fun <I> forItems(resolve: (I) -> T): HeroActions<I> = HeroActions(
        { open(resolve(it)) }, { play(resolve(it)) }, { isSaved(resolve(it)) }, { toggleSaved(resolve(it)) },
    )
}

@Composable
internal fun ProviderHero(
    titles: List<ProviderTitle>, artwork: TmdbService, catalog: ProviderCatalog, remote: Boolean,
    actions: HeroActions<ProviderTitle>, clearFocus: FocusRequester? = null,
) {
    val slides = remember(titles) {
        titles.map { CatalogHeroSlide(it.name.ifBlank { it.provider.name }, it.poster, mediaPresentationLabels(it.watchlistItem()), artworkHeaders = it.posterHeaders) }
    }
    CatalogHero(slides, artwork, remote, actions.forItems { index: Int -> titles[index] },
        clearFocus = clearFocus,
        cached = { catalog.cachedHero(titles[it]) },
        enrich = { catalog.hero(titles[it], artwork) },
    )
}

@Composable
internal fun catalogHeroHeight(remote: Boolean) = if (remote) televisionBrowseMetrics().heroHeight
    else (LocalConfiguration.current.screenHeightDp * .58f).dp.coerceIn(275.dp, 490.dp)

@Composable
internal fun CatalogHero(
    slides: List<CatalogHeroSlide>, artwork: TmdbService, remote: Boolean,
    actions: HeroActions<Int>,
    clearFocus: FocusRequester? = null,
    cached: ((Int) -> CatalogHeroSlide?)? = null,
    enrich: (suspend (Int) -> CatalogHeroSlide)? = null,
) {
    if (slides.isEmpty()) return
    val heroHeight = catalogHeroHeight(remote)
    var televisionPage by remember(slides) { mutableIntStateOf(0) }
    val loops = !remote && slides.size > 1
    val pager = key(slides.size, loops) {
        val initialPage = if (loops) (Int.MAX_VALUE / 2 / slides.size) * slides.size else 0
        rememberPagerState(initialPage = initialPage) { if (loops) Int.MAX_VALUE else slides.size }
    }
    fun slideIndex(page: Int) = if (loops) page % slides.size else page
    var hasFocus by remember { mutableStateOf(false) }
    var visibleInWindow by remember { mutableStateOf(false) }
    val owner = LocalContext.current.findActivity() as? LifecycleOwner
    val lifecycle = owner?.lifecycle?.currentStateFlow?.collectAsState()?.value
    val visible = (remote || visibleInWindow) && lifecycle?.isAtLeast(Lifecycle.State.RESUMED) != false
    LaunchedEffect(slides, remote, pager.settledPage, hasFocus, visible) {
        if (!visible || remote || hasFocus || slides.size < 2) return@LaunchedEffect
        delay(6500)
        if (!pager.isScrollInProgress && pager.settledPage < pager.pageCount - 1) pager.animateScrollToPage(pager.settledPage + 1)
    }
    val background = MaterialTheme.colorScheme.background
    val richSlides = remember(slides) {
        mutableStateMapOf<Int, CatalogHeroSlide>().apply {
            slides.indices.forEach { index -> cached?.invoke(index)?.let { put(index, it) } }
        }
    }
    val activePage = if (remote) televisionPage else slideIndex(pager.settledPage)
    fun displaySlide(index: Int): CatalogHeroSlide = richSlides[index] ?: slides[index]
    LaunchedEffect(slides, activePage, visible) {
        if (!visible || enrich == null) return@LaunchedEffect
        val index = activePage.coerceIn(slides.indices)
        val candidates = if (remote || slides.size == 1) listOf(index) else listOf(index, (index + 1) % slides.size)
        candidates.forEach { candidate ->
            if (candidate !in richSlides) launch {
                try {
                    val loaded = kotlinx.coroutines.withTimeoutOrNull(8_000) { enrich(candidate) } ?: slides[candidate]
                    richSlides[candidate] = loaded
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (candidate !in richSlides) richSlides[candidate] = slides[candidate]
                }
            }
        }
    }
    if (remote) {
        val index = televisionPage.coerceIn(slides.indices)
        TelevisionCatalogHero(
            slide = displaySlide(index),
            clearFocus = clearFocus,
            size = slides.size,
            artwork = artwork,
            saved = actions.isSaved(index),
            move = { direction -> televisionPage = (televisionPage + direction + slides.size) % slides.size },
            play = { actions.play(index) },
            save = { actions.toggleSaved(index) },
            open = { actions.open(index) },
        )
        return
    }
    Box(Modifier.fillMaxWidth().clipToBounds()
        .onGloballyPositioned {
            val bounds = it.boundsInWindow()
            visibleInWindow = bounds.width > 0f && bounds.height > 0f
        }
        .onFocusChanged { hasFocus = it.hasFocus }) {
        HorizontalPager(pager, beyondViewportPageCount = if (loops) 1 else 0) { page ->
            val index = slideIndex(page)
            val slide = displaySlide(index)
            Box(Modifier.fillMaxWidth().height(heroHeight).clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceContainer)) {
                CatalogBannerArtwork(slide.backdrop, artwork, Modifier.matchParentSize().graphicsLayer {
                    val distance = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    scaleX = 1f + distance * .045f
                    scaleY = scaleX
                }, headers = slide.artworkHeaders)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Transparent, .40f to Color.Black.copy(alpha = .12f), 1f to Color.Black)))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, background))))
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 76.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val logo by key(slide.logo, slide.artworkHeaders) {
                        produceState<android.graphics.Bitmap?>(null) {
                            value = slide.logo?.let { artwork.artwork(it, true, headers = slide.artworkHeaders) }
                        }
                    }
                    val image = logo
                    if (image == null || slide.logo == null) {
                        Text(slide.title, color = Color.White, style = MaterialTheme.typography.headlineMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    } else {
                        Image(image.asImageBitmap(), contentDescription = slide.title,
                            Modifier.widthIn(max = 280.dp).heightIn(max = 92.dp), contentScale = ContentScale.Fit)
                    }
                    if (slide.metadata.isNotEmpty()) Text(slide.metadata.joinToString("  ·  "),
                        color = Color.White.copy(alpha = .8f), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
        val index = slideIndex(pager.currentPage).coerceIn(slides.indices)
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CatalogHeroActions(actions.isSaved(index), { actions.play(index) },
                { actions.toggleSaved(index) }, { actions.open(index) })
        }
    }
}

@Composable
private fun CatalogBannerArtwork(
    path: String?, artwork: TmdbService, modifier: Modifier, headers: Map<String, String>,
    animateChanges: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val target = artworkTarget(constraints.maxWidth, constraints.maxHeight, false)
        val cached = remember(path, artwork, target, headers) { path?.let { artwork.cachedBannerArtwork(it, target, headers) } }
        val image by produceState(cached, path, artwork, target, headers) {
            val next = cached ?: path?.let { artwork.artwork(it, wide = true, hero = true, target = target, headers = headers) }
            if (next != null || path == null) value = next
        }
        val bitmap = cached ?: image.takeIf { path != null }
        if (animateChanges) {
            Crossfade(bitmap, Modifier.matchParentSize(), animationSpec = tween(210), label = "TV banner artwork") { frame ->
                if (frame != null) Image(remember(frame) { frame.asImageBitmap() }, null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        } else if (bitmap != null) {
            Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun CatalogHeroActions(
    saved: Boolean, play: () -> Unit, save: () -> Unit, open: () -> Unit,
    focus: Modifier = Modifier, primaryFocus: FocusRequester? = null,
) {
    val quiet = IconButtonDefaults.filledIconButtonColors(
        containerColor = Color.Black.copy(alpha = .64f), contentColor = Color.White,
    )
    Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FilledIconButton(onClick = save, modifier = focus.tvIconFocus(), colors = quiet) {
            Icon(painterResource(if (saved) R.drawable.ic_action_check else R.drawable.ic_action_plus),
                if (saved) "Remove from watchlist" else "Add to watchlist")
        }
        val primary = if (primaryFocus != null) Modifier.focusRequester(primaryFocus).then(focus) else focus
        LightPlaybackButton(onClick = play, modifier = primary.heightIn(min = 48.dp)) {
            Icon(painterResource(R.drawable.ic_action_play), null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            ActionLabel(appStringResource(R.string.ui_home_play))
        }
        FilledIconButton(onClick = open, modifier = focus.tvIconFocus(), colors = quiet) {
            Icon(painterResource(R.drawable.ic_action_info), appStringResource(R.string.app_text_details))
        }
    }
}

internal val LocalTelevisionBannerFocus = staticCompositionLocalOf<FocusRequester?> { null }
internal val LocalTelevisionRailFocus = staticCompositionLocalOf<FocusRequester?> { null }

@Composable
private fun TelevisionCatalogHero(
    slide: CatalogHeroSlide,
    clearFocus: FocusRequester?,
    size: Int,
    artwork: TmdbService,
    saved: Boolean,
    move: (Int) -> Unit,
    play: () -> Unit,
    save: () -> Unit,
    open: () -> Unit,
) {
    val banner = LocalTelevisionBannerFocus.current ?: remember { FocusRequester() }
    val rail = LocalTelevisionRailFocus.current
    val action = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 6.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(catalogHeroHeight(remote = true))
            .focusRequester(banner).focusProperties {
                down = action
                rail?.let { left = it }
            }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionRight || size < 2) false
                else { move(1); true }
            }
            .semantics { contentDescription = slide.title }
            .clip(shape).border(3.dp, if (focused) Color.White else Color.Transparent, shape)
            .background(Color.Black)
            .clickable(role = Role.Button, onClickLabel = appStringResource(R.string.app_text_show_details), onClick = open)) {
            CatalogBannerArtwork(slide.backdrop, artwork, Modifier.matchParentSize(), slide.artworkHeaders, animateChanges = true)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = .90f), .66f to Color.Transparent,
            )))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .44f to Color.Transparent, 1f to Color.Black.copy(alpha = .84f),
            )))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.64f).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val logo by key(slide.logo, slide.artworkHeaders) {
                    produceState<android.graphics.Bitmap?>(null) {
                        value = slide.logo?.let { artwork.artwork(it, true, headers = slide.artworkHeaders) }
                    }
                }
                val logoImage = logo
                if (logoImage != null) Image(logoImage.asImageBitmap(), slide.title, Modifier.widthIn(max = 320.dp).heightIn(max = 110.dp))
                else Text(slide.title, color = Color.White, style = MaterialTheme.typography.headlineLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (slide.metadata.isNotEmpty()) Text(slide.metadata.joinToString("  ·  "), color = Color.White.copy(alpha = .85f),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CatalogHeroActions(saved, play, save, open, Modifier.focusProperties {
                up = banner
                clearFocus?.let { down = it }
            }, action)
        }
    }
}

@Composable
internal fun ProviderPoster(
    title: ProviderTitle, artwork: TmdbService, catalog: ProviderCatalog, modifier: Modifier = Modifier,
    catalogCard: Boolean = false, tmdbKey: String = "", open: () -> Unit,
) {
    val width = if (LocalHomeCardOrientation.current != null) catalogPosterWidth()
        else if (usesTelevisionLayout()) televisionBrowseMetrics().posterWidth else MobileSearchPosterWidth
    key(title.key, title.kind, title.year, tmdbKey) {
        MultimediaCard(title.name, title.poster, artwork, overlay = false, modifier = modifier.width(width), catalogCard = catalogCard,
            loadBackdrop = { listOfNotNull(catalog.cardArtwork(title).backdrop) },
            posterHeaders = title.posterHeaders, quality = title.quality,
            refreshPoster = { listOfNotNull(catalog.cardArtwork(title).poster) },
            fallbackPoster = {
                try { artwork.providerPoster(title.watchlistItem(), tmdbKey)?.let { ArtworkCandidate(it, emptyMap()) } }
                catch (_: java.io.IOException) { null }
                catch (_: org.json.JSONException) { null }
            }, open = open)
    }
}

@Composable
internal fun CatalogContinueWatchingShelf(
    history: List<HistoryItem>,
    artwork: TmdbService,
    resume: (HistoryItem) -> Unit,
    remove: (HistoryItem) -> Unit,
    info: (HistoryItem) -> Unit,
    clear: () -> Unit,
) {
    var actionsFor by remember { mutableStateOf<String?>(null) }
    BackHandler(actionsFor != null) { actionsFor = null }
    ContinueWatchingShelf(history, artwork,
        resume = { actionsFor = null; resume(it) },
        remove = { actionsFor = null; remove(it) },
        info = { actionsFor = null; info(it) },
        clear = { actionsFor = null; clear() },
        actionsFor = actionsFor, showActions = { actionsFor = it },
        onActionCardBounds = {}, refreshArtwork = { emptyList() })
}

@Composable
internal fun ContinueWatchingShelf(
    history: List<HistoryItem>,
    artwork: TmdbService,
    resume: (HistoryItem) -> Unit,
    remove: (HistoryItem) -> Unit,
    info: (HistoryItem) -> Unit,
    clear: () -> Unit,
    actionsFor: String?,
    showActions: (String?) -> Unit,
    onActionCardBounds: (Rect) -> Unit,
    refreshArtwork: suspend (HistoryItem) -> List<ArtworkCandidate>,
    clearRequester: FocusRequester? = null,
) {
    val television = usesTelevisionLayout()
    val settings = LocalDetailSettings.current
    val preferences = settings?.settings?.collectAsState()?.value
    val clearFocus = clearRequester ?: remember { FocusRequester() }
    val firstCardFocus = remember { FocusRequester() }
    val rowState = rememberLazyListState()
    var confirmRemove by remember { mutableStateOf<HistoryItem?>(null) }
    val cancelRemoveFocus = remember { FocusRequester() }
    val removalFocus = remember { mutableStateOf<FocusRequester?>(null) }
    confirmRemove?.let { entry ->
        fun dismiss() { confirmRemove = null }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(appStringResource(R.string.app_text_remove_from_continue_watching)) },
            text = { Text(entry.parentItem().title) },
            confirmButton = {
                DialogActionButton(onClick = { dismiss(); remove(entry) }) {
                    ActionLabel(appStringResource(R.string.ui_action_remove))
                }
            },
            dismissButton = {
                DialogActionButton(onClick = ::dismiss, modifier = Modifier.focusRequester(cancelRemoveFocus)) {
                    ActionLabel(appStringResource(R.string.nuvora_cancel))
                }
            },
        )
        LaunchedEffect(entry) { withFrameNanos { }; cancelRemoveFocus.requestFocus() }
    }
    LaunchedEffect(confirmRemove) {
        if (confirmRemove == null) {
            withFrameNanos { }
            removalFocus.value?.let { runCatching { it.requestFocus() } }
            removalFocus.value = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var confirmClear by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(appStringResource(R.string.ui_continue_watching), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { confirmClear = true }, modifier = Modifier.focusRequester(clearFocus)
                .then(if (television && history.isNotEmpty()) Modifier.focusProperties { down = firstCardFocus } else Modifier)
                .tvFocusHighlight()) {
                ActionLabel(appStringResource(R.string.app_text_clear_all))
            }
        }
        if (confirmClear) androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(appStringResource(R.string.app_text_clear_continue_watching)) },
            text = { Text(appStringResource(R.string.app_text_saved_playback_positions_will_be_removed)) },
            confirmButton = { DialogActionButton(onClick = { confirmClear = false; clear() }) { ActionLabel(appStringResource(R.string.app_text_clear_all)) } },
            dismissButton = { DialogActionButton(onClick = { confirmClear = false }) { ActionLabel(appStringResource(R.string.nuvora_cancel)) } },
        )
        LazyRow(state = rowState, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(history, key = { _, entry -> entry.item.parentPlaybackUrl }, contentType = { _, _ -> "resume" }) { index, entry ->
                val item = entry.item
                val actions = !television && actionsFor == item.url
                val progress = entry.progress.toFloat().coerceIn(0f, 1f)
                val shape = RoundedCornerShape(12.dp)
                val cardFocus = remember { FocusRequester() }
                val actionFocus = remember { FocusRequester() }
                var wasOpen by remember { mutableStateOf(false) }
                LaunchedEffect(actions, television) {
                    if (television && (actions || wasOpen && actionsFor == null)) {
                        withFrameNanos { }
                        if (actions) actionFocus.requestFocus() else cardFocus.requestFocus()
                    }
                    wasOpen = actions
                }
                val activeBounds = if (actions) Modifier.onGloballyPositioned { onActionCardBounds(it.boundsInRoot()) }
                    else Modifier
                Box(Modifier.width(222.dp).aspectRatio(BackdropAspectRatio).then(activeBounds).clip(shape)) {
                    Box(Modifier.matchParentSize().focusRequester(cardFocus)
                        .then(if (television && index == rowState.firstVisibleItemIndex) Modifier.focusRequester(firstCardFocus) else Modifier)
                        .then(if (television) Modifier.focusProperties { up = clearFocus } else Modifier)
                        .tvFocusHighlight(shape).combinedClickable(
                        onClick = { if (actions) showActions(null) else resume(entry) },
                        onLongClick = {
                            if (television) {
                                removalFocus.value = cardFocus
                                confirmRemove = entry
                            } else showActions(if (actions) null else item.url)
                        },
                        onLongClickLabel = appStringResource(R.string.app_text_show_playback_actions),
                    )) {
                        val preferCover = LocalContinueWatchingCover.current
                        val parent = entry.parentItem()
                        val candidates = remember(entry.episodePosterUrl, entry.episodePosterHeaders, item, parent.posterUrl, preferCover) {
                            continueWatchingArtwork(item, entry.episodePosterUrl, entry.episodePosterHeaders, preferCover).let {
                                if (!preferCover || parent.posterUrl.isBlank()) it
                                else (listOf(ArtworkCandidate(parent.posterUrl, parent.headers, fit = true)) + it).distinctBy { image -> image.url }
                            }
                        }
                        val apiKey = preferences?.tmdbKey.orEmpty()
                        val language = preferences?.exploreLanguage ?: "en-US"
                        key(parent.url, parent.tmdbId, parent.imdbId, preferCover, apiKey, language) {
                            TmdbArtwork(null, true, artwork, Modifier.matchParentSize(), alternatives = candidates,
                                cropAlignment = Alignment.Center, fillFittedBackdrop = preferCover,
                                preferredAlternatives = if (preferCover && hasTmdbCatalog(apiKey)) ({
                                    val backdrop = kotlinx.coroutines.withTimeoutOrNull(2_500) {
                                        tmdbLookup {
                                            parent.bannerUrl?.takeIf { parent.source == "tmdb" &&
                                                (it.startsWith("/") || it.startsWith("https://image.tmdb.org/")) }
                                                ?: artwork.providerBackdrop(parent, apiKey, language)
                                        }
                                    }
                                    backdrop?.let { listOf(ArtworkCandidate(it, emptyMap(), fit = false)) }.orEmpty()
                                }) else null,
                                refreshAlternatives = if (item.source == "cloudstream") ({ refreshArtwork(entry) }) else null)
                        }
                        if (LocalShowCatalogQuality.current) {
                            catalogQualityLabel(item.syncData["catalogQuality"], item.title)?.let { quality ->
                                CatalogCardQualityBadge(quality, Modifier.align(Alignment.TopStart).padding(6.dp))
                            }
                        }
                        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .94f))))
                            .padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val seriesTitle = entry.parentItem().title
                            Text(seriesTitle, color = Color.White, style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            entry.episodeTitle?.takeIf { entry.item.kind != MediaKind.movie && it.isNotBlank() && it != seriesTitle }?.let { episode ->
                                Text(episode, color = Color.White.copy(alpha = .83f), style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(watchPositionLabel(entry), color = Color.White.copy(alpha = .83f),
                                style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = MaterialTheme.colorScheme.primary, trackColor = Color.White.copy(alpha = .35f))
                        }
                    }
                    if (actions && !television) {
                        Row(Modifier.align(Alignment.Center).clip(shape).background(Color.Black.copy(alpha = .88f))) {
                            PlayerIcon(R.drawable.ic_action_trash, appStringResource(R.string.app_text_remove_from_continue_watching), Modifier.focusRequester(actionFocus)) {
                                showActions(null)
                                remove(entry)
                            }
                            PlayerIcon(R.drawable.ic_action_info, appStringResource(R.string.app_text_more_info)) {
                                showActions(null)
                                info(entry)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal val LocalContinueWatchingCover = staticCompositionLocalOf { false }

internal fun continueWatchingArtwork(item: MediaItem, episodePoster: String?, episodeHeaders: Map<String, String>, preferCover: Boolean = false): List<ArtworkCandidate> {
    val providerHeaders = item.headers.takeIf { item.source == "cloudstream" }.orEmpty()
    val cover = item.posterUrl.takeIf(String::isNotBlank)?.let { ArtworkCandidate(it, providerHeaders, fit = preferCover) }
    return listOfNotNull(
        cover.takeIf { preferCover },
        episodePoster?.takeIf(String::isNotBlank)?.let { ArtworkCandidate(it, episodeHeaders.ifEmpty { providerHeaders }) },
        item.bannerUrl?.takeIf(String::isNotBlank)?.let { ArtworkCandidate(it, providerHeaders) },
        cover.takeUnless { preferCover },
    ).distinctBy { it.url }
}

private fun watchClock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    val minutes = (seconds / 60L) % 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3600L) "${seconds / 3600L}:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

internal fun watchTimeLeftLabel(entry: HistoryItem): String = "${watchClock(entry.duration - entry.position)} left"

internal fun watchPositionLabel(entry: HistoryItem): String {
    val episode = if (entry.item.kind == MediaKind.movie) ""
        else episodeDisplayTag(entry.season, entry.episode)?.let { "$it · " }.orEmpty()
    val remaining = if (entry.duration > 0) " · ${watchTimeLeftLabel(entry)}" else ""
    return "$episode${watchClock(entry.position)}$remaining"
}
