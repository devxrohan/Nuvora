package com.devxrohan.nuvora

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun AppUpdateDialog(repository: ReleaseRepository?, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var operationError by remember { mutableStateOf<Int?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var apk by remember { mutableStateOf<File?>(null) }
    var needsPermission by remember { mutableStateOf(false) }
    val installed = remember(context) { AppUpdates.installedVersion(context) }
    val state by key(repository, installed, attempt) {
        produceState<AppUpdateState>(AppUpdateState.Checking) {
            value = if (repository == null) AppUpdateState.NotConfigured else AppUpdates.check(repository, installed)
        }
    }

    val result = state
    val release = (result as? AppUpdateState.Available)?.release
    val asset = release?.let(AppUpdateInstaller::asset)
    fun install(file: File) {
        operationError = null
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                needsPermission = true
            } else {
                needsPermission = false
                AppUpdateInstaller.install(context, file)
            }
        } catch (failure: Exception) {
            AppLogger.warn("Couldn't open the update installer", failure)
            operationError = R.string.update_installer_unavailable
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (release != null) appStringResource(R.string.update_available_title, release.tag)
            else appStringResource(R.string.update_check)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (result) {
                    AppUpdateState.Checking -> {
                        AppLoadingIndicator()
                        Text(appStringResource(R.string.app_text_checking_the_release_feed))
                    }
                    AppUpdateState.Current -> Text(appStringResource(R.string.app_text_nuvora_is_up_to_date))
                    AppUpdateState.NotConfigured -> Text(appStringResource(R.string.update_feed_unconfigured))
                    AppUpdateState.NoRelease -> Text(appStringResource(R.string.app_text_no_public_release_is_available_from_the_configured_feed))
                    is AppUpdateState.Failed -> Text(result.reason, color = MaterialTheme.colorScheme.error)
                    is AppUpdateState.Available -> {
                        Text(appStringResource(R.string.update_installed_version, installed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (result.release.notes.isNotBlank()) Text(result.release.notes)
                    }
                }
                if (downloading) {
                    AppLoadingIndicator()
                    Text(appStringResource(R.string.update_downloading))
                } else if (apk != null) Text(appStringResource(R.string.update_install_ready))
                if (needsPermission) {
                    Text(appStringResource(R.string.update_allow_install_hint))
                    TextButton(onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
                        } catch (_: ActivityNotFoundException) {
                            operationError = R.string.update_installer_unavailable
                        }
                    }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.update_allow_install)) }
                }
                operationError?.let { Text(appStringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when {
                apk != null -> TextButton(onClick = { apk?.let(::install) }, modifier = Modifier.tvFocusHighlight()) {
                    Text(appStringResource(R.string.update_install))
                }
                release != null && asset != null -> TextButton(enabled = !downloading, onClick = {
                    downloading = true
                    operationError = null
                    scope.launch {
                        try {
                            apk = AppUpdateInstaller.prepare(context, release, asset)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            AppLogger.warn("Couldn't prepare app update", failure)
                            operationError = R.string.update_download_failed
                        } finally {
                            downloading = false
                        }
                        apk?.let(::install)
                    }
                }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.update_download)) }
                release != null -> TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page.toString())))
                        close()
                    } catch (_: ActivityNotFoundException) {
                        operationError = R.string.app_text_no_browser_is_available_to_open_github
                    }
                }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.app_text_open_release)) }
                result is AppUpdateState.Failed || result == AppUpdateState.NoRelease ->
                    TextButton(onClick = { attempt++ }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.setup_retry)) }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = close, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.nuvora_close)) } },
    )
}
