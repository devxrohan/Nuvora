package com.devxrohan.nuvora

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun wantsImmersiveMode(playerOpen: Boolean, television: Boolean, fullScreenSetting: Boolean): Boolean =
    playerOpen || television && fullScreenSetting

internal val LocalMobileFullscreen = staticCompositionLocalOf { false }

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun browsingStatusBarInsets(): WindowInsets =
    if (LocalMobileFullscreen.current) WindowInsets.statusBarsIgnoringVisibility else WindowInsets.statusBars

@Composable
internal fun Modifier.browsingStatusBarPadding(): Modifier = windowInsetsPadding(browsingStatusBarInsets())

@Composable
internal fun Modifier.browsingSafeDrawingPadding(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.union(browsingStatusBarInsets()))

@Composable
internal fun BrowsingDialogStatusBar() {
    if (!LocalMobileFullscreen.current) return
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: return
    DisposableEffect(window, view) {
        val controller = WindowCompat.getInsetsController(window, view)
        val status = WindowInsetsCompat.Type.statusBars()
        controller.hide(status)
        onDispose { controller.show(status) }
    }
}

@Composable
internal fun ActivityImmersiveMode(enabled: Boolean, hideStatusBar: Boolean = false) {
    if (!enabled && !hideStatusBar) return
    val view = LocalView.current
    val activity = view.context.findActivity() ?: return
    LocalConfiguration.current
    if (activity.isInMultiWindowMode) return
    val window = activity.window
    DisposableEffect(window, view, enabled) {
        val controller = WindowCompat.getInsetsController(window, view)
        val behavior = controller.systemBarsBehavior
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        val previous = ViewCompat.getRootWindowInsets(view)
        val visible = (if (previous?.isVisible(status) != false) status else 0) or
            (if (previous?.isVisible(navigation) != false) navigation else 0)
        if (enabled) controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(if (enabled) WindowInsetsCompat.Type.systemBars() else status)
        onDispose {
            controller.systemBarsBehavior = behavior
            controller.show(if (enabled) visible or status else status)
        }
    }
}

/** Keep the orientation request across the resolver-to-player handoff. */
@Composable
internal fun PlaybackLandscapeReady(active: Boolean, television: Boolean): Boolean {
    if (!active || television) return true
    val activity = LocalView.current.context.findActivity() ?: return true
    val configuration = LocalConfiguration.current
    DisposableEffect(activity) {
        val previous = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity.requestedOrientation = previous }
    }
    return activity.isInMultiWindowMode || configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
}
