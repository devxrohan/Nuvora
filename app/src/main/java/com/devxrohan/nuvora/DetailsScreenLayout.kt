package com.devxrohan.nuvora


import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

internal val LocalTvOverscan = compositionLocalOf { 0.dp }

internal class TelevisionDetailFocus {
    val back = FocusRequester()
    var playEntryApplied = false
    var fallbackEntryApplied = false
    var play by mutableStateOf<FocusRequester?>(null)
    var retry by mutableStateOf<FocusRequester?>(null)
    var actionsFocused by mutableStateOf(false)
    var restoreEpisode by mutableStateOf<String?>(null)
    var rememberEpisode: (String) -> Unit = {}
}

internal val LocalDetailListState = compositionLocalOf<LazyListState?> { null }
internal val LocalTelevisionDetailFocus = compositionLocalOf<TelevisionDetailFocus?> { null }
private val LocalDetailClose = compositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun rememberTelevisionDetailFocus(television: Boolean): TelevisionDetailFocus? {
    var savedEpisode by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = remember(television) {
        if (television) TelevisionDetailFocus().apply { restoreEpisode = savedEpisode } else null
    }
    LaunchedEffect(focus) { savedEpisode = null }
    SideEffect { focus?.rememberEpisode = { savedEpisode = it } }
    return focus
}

@Composable
internal fun DetailsScreenDialog(close: () -> Unit, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val television = usesTelevisionLayout()
    val focus = rememberTelevisionDetailFocus(television)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BrowsingDialogStatusBar()
        val view = LocalView.current
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focus, windowFocused) {
            if (focus == null || !windowFocused || focus.fallbackEntryApplied || focus.restoreEpisode != null) return@LaunchedEffect
            withFrameNanos { }
            focus.fallbackEntryApplied = true
            if (focus.play == null) runCatching { focus.back.requestFocus() }
        }
        val useDarkIcons = MaterialTheme.colorScheme.background.luminance() > .45f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let {
                it.setWindowAnimations(0)
                WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = useDarkIcons
            }
        }
        Surface(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (!television || (event.key != Key.ButtonB && event.key != Key.Escape)) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) close()
            true
        }, color = MaterialTheme.colorScheme.background) {
            Box(Modifier.pageEntrance(Unit)) {
                CompositionLocalProvider(LocalTelevisionDetailFocus provides focus, LocalDetailClose provides close) {
                    BoxWithConstraints(Modifier.fillMaxSize().then(if (television) Modifier else Modifier.browsingSafeDrawingPadding()),
                        content = content)
                }
                if (!television) Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(browsingStatusBarInsets())
                    .background(MaterialTheme.colorScheme.surfaceContainer))
            }
        }
    }
}

@Composable
internal fun DetailNavigationBar(close: () -> Unit, saved: Boolean, releaseItem: MediaItem? = null, toggleSaved: () -> Unit) {
    val television = usesTelevisionLayout()
    if (television) return
    val background = MaterialTheme.colorScheme.surfaceContainer
    Surface(color = background, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close, modifier = Modifier.tvIconFocus()) {
                Icon(painterResource(R.drawable.ic_action_back), appStringResource(R.string.setup_previous))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = toggleSaved, modifier = Modifier.tvIconFocus()) {
                    Icon(painterResource(if (saved) R.drawable.ic_action_watchlist_filled else R.drawable.ic_action_watchlist),
                        if (saved) "Remove from watchlist" else "Add to watchlist", tint = Color.White)
                }
                releaseItem?.let { ReleaseAlertButton(it) }
            }
        }
    }
}

@Composable
internal fun MobileDetailArtwork(
    image: String?, catalog: TmdbService, headers: Map<String, String> = emptyMap(),
    artworkContent: (@Composable (Modifier) -> Unit)? = null,
) {
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().aspectRatio(BackdropAspectRatio)) {
        if (artworkContent != null) artworkContent(Modifier.matchParentSize())
        else TmdbArtwork(image, true, catalog, Modifier.matchParentSize(), hero = true, flat = true, shimmer = true, headers = headers)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(.58f to Color.Transparent, 1f to background)))
    }
}

@Composable
internal fun DetailHero(
    image: String?,
    catalog: TmdbService,
    wide: Boolean,
    poster: String? = null,
    headers: Map<String, String> = emptyMap(),
    artworkContent: (@Composable (Modifier) -> Unit)? = null,
    heading: @Composable () -> Unit,
) {
    if (usesTelevisionLayout()) {
        TelevisionDetailHero(image, poster, catalog, headers, artworkContent, heading)
        return
    }
    if (!wide) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val artModifier = Modifier.fillMaxWidth().aspectRatio(BackdropAspectRatio)
            if (artworkContent != null) artworkContent(artModifier)
            else TmdbArtwork(image, true, catalog, artModifier, hero = true, headers = headers)
            heading()
        }
        return
    }
    val backdrop = MaterialTheme.colorScheme.background
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val height = (maxWidth * .38f).coerceIn(264.dp, 440.dp)
        if (artworkContent != null) artworkContent(Modifier.matchParentSize())
        else TmdbArtwork(image, true, catalog, Modifier.matchParentSize(), hero = true, headers = headers)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to backdrop, .32f to backdrop.copy(alpha = .98f), .57f to backdrop.copy(alpha = .80f),
            .78f to backdrop.copy(alpha = .24f), 1f to Color.Transparent,
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to backdrop.copy(alpha = .13f), .60f to Color.Transparent, 1f to backdrop,
        )))
        Column(
            Modifier.fillMaxWidth(.58f).heightIn(min = height).padding(top = 24.dp, end = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            heading()
        }
    }
}

@Composable
private fun TelevisionDetailHero(
    backdrop: String?, poster: String?, artwork: TmdbService, headers: Map<String, String>,
    artworkContent: (@Composable (Modifier) -> Unit)?, heading: @Composable () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    val heroImage = backdrop?.takeIf(String::isNotBlank) ?: poster
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val height = (maxWidth * .32f).coerceIn(250.dp, 360.dp)
        if (artworkContent != null || !heroImage.isNullOrBlank()) {
            if (artworkContent != null) artworkContent(Modifier.matchParentSize())
            else TmdbArtwork(heroImage, true, artwork, Modifier.matchParentSize(), hero = true, flat = true, shimmer = true, headers = headers,
                fallback = {
                    if (!poster.isNullOrBlank() && poster != heroImage) {
                        TmdbArtwork(poster, true, artwork, Modifier.matchParentSize(), hero = true, flat = true,
                            shimmer = true, headers = headers)
                    }
                })
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to background.copy(alpha = .66f), .44f to background.copy(alpha = .42f),
                .8f to Color.Transparent,
            )))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .54f to Color.Transparent, 1f to background,
            )))
        }
        Column(Modifier.fillMaxWidth().heightIn(min = height).padding(horizontal = 32.dp + LocalTvOverscan.current)
            .padding(top = 56.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.Bottom) {
            heading()
        }
        val navigation = LocalTelevisionDetailFocus.current
        val close = LocalDetailClose.current
        if (navigation != null && close != null) {
            IconButton(onClick = close, modifier = Modifier.align(Alignment.TopStart)
                .padding(LocalTvOverscan.current).padding(start = 24.dp, top = 10.dp)
                .focusRequester(navigation.back).focusProperties { (navigation.play ?: navigation.retry)?.let { down = it } }.tvIconFocus(),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = .45f),
                    contentColor = Color.White)) {
                Icon(painterResource(R.drawable.ic_action_back), appStringResource(R.string.setup_previous))
            }
        }
    }
}

@Composable
internal fun rememberEpisodeScrollRestore(state: LazyListState, ready: Boolean): () -> Unit {
    var savedIndex by rememberSaveable { mutableIntStateOf(-1) }
    var savedOffset by rememberSaveable { mutableIntStateOf(0) }
    val restoreOnEntry = remember { savedIndex >= 0 }
    LaunchedEffect(state, ready) {
        if (!restoreOnEntry || !ready || savedIndex < 0) return@LaunchedEffect
        val index = savedIndex
        val offset = savedOffset
        savedIndex = -1
        withFrameNanos { }
        if (!state.isScrollInProgress && index < state.layoutInfo.totalItemsCount) {
            state.requestScrollToItem(index, offset)
        }
    }
    return {
        savedIndex = state.firstVisibleItemIndex
        savedOffset = state.firstVisibleItemScrollOffset
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailContentLayout(
    state: LazyListState = rememberLazyListState(),
    spacing: androidx.compose.ui.unit.Dp = 12.dp,
    overview: LazyListScope.() -> Unit,
    episodes: LazyListScope.() -> Unit = {},
    related: LazyListScope.() -> Unit = {},
) {
    val actionsFocused = LocalTelevisionDetailFocus.current?.actionsFocused == true
    LaunchedEffect(state, actionsFocused) {
        if (actionsFocused && !state.isScrollInProgress &&
            (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0)) {
            state.requestScrollToItem(0)
        }
    }
    val defaultSpec = LocalBringIntoViewSpec.current
    val television = usesTelevisionLayout()
    val detailSpec = remember {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val end = offset + size
                return when {
                    offset >= 0f && end <= containerSize -> 0f
                    offset <= 0f && end >= containerSize -> 0f
                    kotlin.math.abs(offset) < kotlin.math.abs(end - containerSize) -> offset
                    else -> end - containerSize
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides if (television) detailSpec else defaultSpec,
        LocalDetailListState provides state,
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(spacing)) {
            overview()
            episodes()
            related()
        }
    }
}
