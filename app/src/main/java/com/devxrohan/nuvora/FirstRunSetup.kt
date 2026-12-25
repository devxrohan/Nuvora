package com.devxrohan.nuvora

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun onboardingBackground(): Brush {
    val colors = MaterialTheme.colorScheme
    val background = colors.background.copy(alpha = 1f)
    val tint = colors.primaryContainer.copy(alpha = .34f).compositeOver(background)
    return Brush.verticalGradient(listOf(tint, background, background))
}

private enum class SetupStep(@StringRes val heading: Int, @StringRes val description: Int) {
    Welcome(R.string.setup_welcome_to_nuvora, 0),
    Language(R.string.setup_app_language, 0),
    NuvioAccount(R.string.setup_nuvio_account, R.string.setup_nuvio_account_hint),
    ProviderLanguages(R.string.setup_provider_languages, R.string.setup_provider_languages_hint),
    Media(R.string.setup_media, R.string.setup_media_hint),
    Layout(R.string.setup_layout, R.string.setup_layout_hint),
}

@Composable
internal fun FirstRunSetup(
    settings: SettingsState,
    repository: SettingsRepository,
    notificationsEnabled: Boolean,
    accountPage: @Composable (close: () -> Unit) -> Unit,
    requestUpdatePermission: () -> Unit,
) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext
    val account = remember(app) { NuvioCloudAccount(app) }
    val accountRevision by NuvioCloudAccount.sessionChanges.collectAsState()
    val accountConnected = remember(account, accountRevision) { account.email() != null }
    val step = SetupStep.entries[index.coerceIn(SetupStep.entries.indices)]
    val nextFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    val languageOptions = remember { appLanguageOptions().sortedBy { it.first != "en" } }
    val appLanguageChoices = listOf("" to appStringResource(R.string.setup_system_default)) + languageOptions
    LaunchedEffect(step, remote, accountOpen) {
        if (remote && !accountOpen) {
            withFrameNanos { }
            runCatching { nextFocus.requestFocus() }
        }
    }
    BackHandler(index > 0 && !accountOpen) { index-- }
    val frame = Modifier.fillMaxSize().then(if (remote) Modifier
        .graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            clip = true
        }
        .background(Color.Black) else Modifier)
    SetupTransition(accountOpen, modifier = frame, transitionSpec = {
        val direction = if (targetState) 1 else -1
        (slideInHorizontally(tween(290)) { it / 3 * direction } + fadeIn(tween(220))) togetherWith
            (slideOutHorizontally(tween(250)) { -it / 5 * direction } + fadeOut(tween(180)))
    }, label = "Setup account") { showAccount ->
        if (showAccount) {
            accountPage { accountOpen = false }
        } else {
            Box(Modifier.fillMaxSize().background(onboardingBackground())) {
                Column(
                    Modifier.safeDrawingPadding().fillMaxSize().padding(horizontal = if (remote) 34.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().weight(1f)
                        .padding(top = 22.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (step != SetupStep.Welcome) NuvoraWordmark(18.dp)
                        LinearProgressIndicator(
                            progress = { (index + 1f) / SetupStep.entries.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SetupTransition(step, modifier = Modifier.fillMaxWidth().weight(1f),
                            transitionSpec = { fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(80)) },
                            label = "Setup step") { shownStep ->
                            val scrollState = rememberScrollState()
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val height = maxHeight
                                Column(
                                    Modifier.fillMaxWidth().verticalScroll(scrollState).heightIn(min = height),
                                    verticalArrangement = Arrangement.spacedBy(12.dp,
                                        if (shownStep == SetupStep.Welcome) Alignment.CenterVertically else Alignment.Top),
                                ) {
                                    if (shownStep != SetupStep.Welcome) Text(appStringResource(shownStep.heading),
                                        color = androidx.compose.ui.graphics.Color.White,
                                        style = MaterialTheme.typography.headlineMedium)
                                    if (shownStep.description != 0) Text(appStringResource(shownStep.description),
                                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = .78f))
                                    when (shownStep) {
                                        SetupStep.Welcome -> SetupWelcome(notificationsEnabled, requestUpdatePermission)
                                        SetupStep.Language -> appLanguageChoices.chunked(if (remote) 2 else 1).forEach { row ->
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                row.forEach { (code, label) ->
                                                    Box(Modifier.weight(1f)) {
                                                        SetupChoice(label, code == settings.language.orEmpty()) {
                                                            repository.setLanguage(code.ifBlank { null })
                                                        }
                                                    }
                                                }
                                                if (remote && row.size == 1) Spacer(Modifier.weight(1f))
                                            }
                                        }
                                        SetupStep.NuvioAccount -> {
                                            val shape = RoundedCornerShape(18.dp)
                                            Button(onClick = { accountOpen = true }, shape = shape,
                                                modifier = Modifier.fillMaxWidth().height(52.dp).tvFocusHighlight(shape)) {
                                                ActionLabel(appTranslatedText(if (accountConnected) "Manage Nuvio account" else "Add Nuvio account"))
                                            }
                                        }
                                        SetupStep.ProviderLanguages -> {
                                            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                                            setupProviderLanguages.forEach { code ->
                                                val label = java.util.Locale.forLanguageTag(code).getDisplayLanguage(locale)
                                                val selected = code in settings.providerLanguages
                                                SetupChoice(label, selected, multiple = true) {
                                                    repository.setProviderLanguages(if (selected) settings.providerLanguages - code else settings.providerLanguages + code)
                                                }
                                            }
                                        }
                                        SetupStep.Media -> {
                                            val selected = settings.setupMediaFilters
                                            SetupChoice(appStringResource(R.string.setup_all), selected.isEmpty(), multiple = true) {
                                                repository.setSetupMediaFilters(emptySet())
                                            }
                                            CatalogSearchFilter.entries.filterNot { it == CatalogSearchFilter.All }.forEach { filter ->
                                                SetupChoice(filter.displayLabel(), filter in selected, multiple = true) {
                                                    repository.setSetupMediaFilters(if (filter in selected) selected - filter else selected + filter)
                                                }
                                            }
                                        }
                                        SetupStep.Layout -> BrowseLayout.entries.forEach { layout ->
                                            SetupChoice(appStringResource(layout.labelResource), settings.browseLayout == layout) { repository.setBrowseLayout(layout) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    SetupFooter(
                        back = if (index > 0) ({ index-- }) else null,
                        skip = if (step != SetupStep.Layout) repository::completeSetup else null,
                        finish = step == SetupStep.Layout,
                        nextFocus = nextFocus,
                        next = { if (step == SetupStep.Layout) repository.completeSetup() else index++ },
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupFooter(back: (() -> Unit)?, skip: (() -> Unit)?, finish: Boolean, nextFocus: FocusRequester, next: () -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(vertical = 8.dp)) {
        val stacked = maxWidth < 310.dp || LocalDensity.current.fontScale > 1.3f
        val nextAction: @Composable (Modifier) -> Unit = { modifier ->
            Button(onClick = next, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = modifier.height(50.dp).focusRequester(nextFocus).tvFocusHighlight()) {
                ActionLabel(appStringResource(if (finish) R.string.setup_done else R.string.setup_next))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                back?.let { action ->
                    SetupSecondaryAction(R.string.setup_previous, Modifier.weight(1f), action)
                }
                skip?.let { action ->
                    SetupSecondaryAction(R.string.setup_skip, Modifier.weight(1f), action)
                }
                if (!stacked) nextAction(Modifier.weight(1.4f))
            }
            if (stacked) nextAction(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SetupSecondaryAction(@StringRes label: Int, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier = modifier.height(48.dp).tvFocusHighlight()) {
        ActionLabel(appStringResource(label))
    }
}

@Composable
private fun SetupWelcome(notificationsEnabled: Boolean, requestNotifications: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(context) {
        context.packageManager.getApplicationIcon(context.packageName).toBitmap(width = 192, height = 192).asImageBitmap()
    }
    val displayBrowserError = appStringResource(R.string.setup_could_not_open_link)
    fun open(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, displayBrowserError, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(icon, contentDescription = null, modifier = Modifier.size(80.dp).clip(shape))
        Text(appStringResource(R.string.setup_welcome_to_nuvora), style = MaterialTheme.typography.headlineMedium,
            color = androidx.compose.ui.graphics.Color.White,
            textAlign = TextAlign.Center)
        SetupWelcomeAction(R.string.setup_star_github, star = true) {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/devxrohan/Nuvora")))
        }
        SetupWelcomeAction(
            if (notificationsEnabled) R.string.setup_notifications_enabled else R.string.setup_allow_notifications,
            confirmed = notificationsEnabled,
            onClick = { if (!notificationsEnabled) requestNotifications() },
        )
    }
}

@Composable
private fun SetupWelcomeAction(@StringRes label: Int, star: Boolean = false, confirmed: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(if (confirmed) colors.primaryContainer else colors.surfaceContainerHigh, tween(250), label = "Welcome action background")
    val foreground by animateColorAsState(if (confirmed) colors.onPrimaryContainer else colors.onSurface, tween(250), label = "Welcome action text")
    Surface(onClick = onClick, shape = shape, color = background, contentColor = foreground,
        border = BorderStroke(1.dp, if (confirmed) colors.primary else colors.outlineVariant),
        modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(56.dp).tvFocusHighlight(shape)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            if (star) {
                Surface(shape = RoundedCornerShape(12.dp), color = colors.primaryContainer) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_setup_star), contentDescription = null,
                            modifier = Modifier.size(20.dp), tint = colors.onPrimaryContainer)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            SetupTransition(label, modifier = Modifier.weight(1f, fill = false),
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(120)) }, label = "Notification confirmation") { displayedLabel ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (displayedLabel == R.string.setup_notifications_enabled) {
                        Icon(painterResource(R.drawable.ic_action_check), contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                    ActionLabel(appStringResource(displayedLabel), Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun SetupChoice(label: String, selected: Boolean, multiple: Boolean = false, click: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tvFocusHighlight(shape)
            .selectable(selected, role = if (multiple) Role.Checkbox else Role.RadioButton, onClick = click)
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Checkbox(selected, onCheckedChange = null)
            Text(label)
        }
    }
}

private val setupProviderLanguages = listOf("en", "hi", "ta", "te", "ml", "kn", "ja", "ko", "es", "fr", "ar")

@Composable
internal fun <T> SetupTransition(
    targetState: T,
    modifier: Modifier = Modifier,
    transitionSpec: androidx.compose.animation.AnimatedContentTransitionScope<T>.() -> androidx.compose.animation.ContentTransform,
    label: String,
    content: @Composable (T) -> Unit,
) {
    if (usesTelevisionLayout()) {
        Box(modifier) { key(targetState) { content(targetState) } }
    } else {
        AnimatedContent(targetState, modifier, transitionSpec = transitionSpec, label = label) { content(it) }
    }
}
