package com.devxrohan.nuvora

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun NuvioAccountPage(
    artwork: TmdbService,
    close: () -> Unit,
    install: suspend (String) -> Unit,
    backup: (() -> JSONObject)? = null,
    restore: (suspend (JSONObject) -> Unit)? = null,
    syncViewing: (suspend (NuvioCloudAccount) -> NuvioProgressSync)? = null,
    onboarding: Boolean = false,
) {
    val app = LocalContext.current.applicationContext
    val account = remember(app) { NuvioCloudAccount(app) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val backFocus = remember { FocusRequester() }
    val emailFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val modeFocus = remember { FocusRequester() }
    val remote = usesTelevisionLayout()
    val sessionRevision by NuvioCloudAccount.sessionChanges.collectAsState()
    var connected by remember { mutableStateOf(account.email() != null) }
    val profile by produceState(account.accountProfile(), account, sessionRevision, connected) {
        value = account.accountProfile()
        if (connected) {
            kotlinx.coroutines.withTimeoutOrNull(6_000) { tmdbLookup { account.primaryProfile() } }?.let { value = it }
        }
    }
    val profileName = profile.name
    var email by rememberSaveable { mutableStateOf(account.email().orEmpty()) }
    var password by remember { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    fun back() {
        if (!busy) {
            keyboard?.hide()
            close()
        }
    }

    fun runAccountAction(action: suspend () -> Unit) {
        if (busy) return
        keyboard?.hide()
        busy = true
        failed = false
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed = true
                status = error.message ?: "Account request failed"
            } finally {
                password = ""
                busy = false
            }
        }
    }

    fun authenticate() = runAccountAction {
        if (creating) {
            require(password.length >= 6) { "Use at least six characters for your password." }
            connected = account.createAccount(email, password)
            if (!connected) {
                creating = false
                status = "Check your inbox to verify your email, then sign in."
                return@runAccountAction
            }
        } else {
            account.signIn(email, password)
            connected = true
        }
        creating = false
        status = account.syncFromScreen(install, backup, restore, syncViewing)
    }

    val canSubmit = !busy && email.isNotBlank() && password.isNotBlank()
    BackHandler(onBack = ::back)
    LaunchedEffect(remote) {
        if (remote) {
            withFrameNanos { }
            runCatching { backFocus.requestFocus() }
        }
    }

    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxSize().background(onboardingBackground()).browsingSafeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight()
            .padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(onClick = ::back, enabled = !busy, modifier = Modifier.focusRequester(backFocus)
                    .then(if (remote && !connected) Modifier.focusProperties { down = emailFocus } else Modifier).tvIconFocus()) {
                    Icon(painterResource(R.drawable.ic_action_back), appStringResource(R.string.setup_previous), tint = Color.White)
                }
                NuvoraWordmark(18.dp)
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = navigationEndPadding(20.dp)),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val heading = when {
                    connected -> "Nuvio account connected"
                    creating -> "Create your Nuvio account"
                    else -> "Connect your Nuvio account"
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (connected) {
                        TmdbArtwork(profile.avatarUrl, false, artwork, Modifier.size(52.dp).clip(CircleShape),
                            profile = true, fallback = {
                                val profileColor = profile.avatarColor?.let { hex ->
                                    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
                                }
                                Box(Modifier.fillMaxSize().background(profileColor ?: colors.primaryContainer), contentAlignment = Alignment.Center) {
                                    Text((profileName ?: email).take(1).uppercase(), color = if (profileColor == null) colors.onPrimaryContainer else Color.White,
                                        style = MaterialTheme.typography.titleLarge)
                                }
                            })
                    } else ProviderBadge("Nuvio", NUVIO_SEARCH_ICON, artwork, Modifier.size(56.dp), iconPadding = 1.dp)
                    SetupTransition(heading, Modifier.weight(1f), transitionSpec = {
                        fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(100))
                    }, label = "Account heading") { shown ->
                        Text(appTranslatedText(shown), style = MaterialTheme.typography.headlineSmall,
                            color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!connected) Text(appTranslatedText("Bring your Continue Watching, Watchlist and installed add-ons with you."),
                    style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .78f))

                Surface(Modifier.fillMaxWidth().then(if (remote) Modifier else Modifier.animateContentSize(tween(240))), shape = shape,
                    color = colors.surfaceContainer, border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .6f))) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (connected) {
                            Text(profileName ?: email, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            if (profileName != null) Text(email, style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Button(onClick = ::back, enabled = !busy,
                                modifier = Modifier.fillMaxWidth().height(50.dp).tvFocusHighlight(shape)) {
                                ActionLabel(appStringResource(if (onboarding) R.string.setup_next else R.string.ui_setup_done))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { runAccountAction { status = account.syncFromScreen(install, backup, restore, syncViewing) } },
                                    enabled = !busy, modifier = Modifier.weight(1f).height(48.dp).tvFocusHighlight(shape)) {
                                    ActionLabel(appTranslatedText("Sync now"))
                                }
                                TextButton(onClick = { account.signOut(); connected = false; status = null; failed = false },
                                    enabled = !busy, modifier = Modifier.weight(1f).height(48.dp).tvFocusHighlight(shape)) {
                                    ActionLabel(appTranslatedText("Sign out"))
                                }
                            }
                        } else {
                            AccountInput(email, { email = it }, "Email address",
                                Modifier.fillMaxWidth().focusRequester(emailFocus).focusProperties { down = passwordFocus; up = backFocus },
                                enabled = !busy, keyboard = KeyboardOptions(keyboardType = KeyboardType.Email),
                                focusBelow = { passwordFocus.requestFocus() })
                            AccountInput(password, { password = it }, "Password",
                                Modifier.fillMaxWidth().focusRequester(passwordFocus).focusProperties {
                                    up = emailFocus
                                    down = if (canSubmit) submitFocus else modeFocus
                                },
                                enabled = !busy, keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(),
                                focusBelow = { (if (canSubmit) submitFocus else modeFocus).requestFocus() })
                            SetupTransition(creating, transitionSpec = {
                                fadeIn(tween(220, delayMillis = 70)) togetherWith fadeOut(tween(100))
                            }, label = "Sign in or registration") { registering ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Button(onClick = ::authenticate, enabled = canSubmit,
                                        modifier = Modifier.fillMaxWidth().height(50.dp).focusRequester(submitFocus)
                                            .focusProperties { up = passwordFocus; down = modeFocus }.tvFocusHighlight(shape)) {
                                        ActionLabel(appTranslatedText(if (registering) "Create account" else "Sign in"))
                                    }
                                    TextButton(onClick = { creating = !creating; status = null; failed = false },
                                        enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(modeFocus)
                                            .focusProperties { up = if (canSubmit) submitFocus else passwordFocus }.tvFocusHighlight(shape)) {
                                        ActionLabel(appTranslatedText(if (registering) "Already have an account? Sign in" else "Create an account"))
                                    }
                                }
                            }
                        }
                        AnimatedVisibility(busy) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        status?.let { Text(appTranslatedText(it), style = MaterialTheme.typography.bodyMedium,
                            color = if (failed) colors.error else colors.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}
