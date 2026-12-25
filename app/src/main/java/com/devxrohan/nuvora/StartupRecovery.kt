package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

internal enum class StartupJob(val issue: String) {
    Providers("Installed providers could not be restored."),
    Downloads("The download queue could not be restored."),
}

internal enum class StartupStatus { Idle, Recovering, Ready, Failed }

internal suspend fun attemptStartupRecovery(job: suspend () -> Unit, onFailure: (Exception) -> Unit): StartupStatus = try {
    job()
    StartupStatus.Ready
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    onFailure(failure)
    StartupStatus.Failed
}

internal data class StartupRecovery(val status: StartupStatus, val retry: () -> Unit)

@Composable
internal fun rememberStartupRecovery(
    key: Any,
    job: StartupJob,
    enabled: Boolean = true,
    restore: suspend () -> Unit,
): StartupRecovery {
    var attempt by remember(key, job) { mutableIntStateOf(0) }
    var status by remember(key, job) { mutableStateOf(StartupStatus.Idle) }
    val run by rememberUpdatedState(restore)
    LaunchedEffect(key, job, enabled, attempt) {
        if ((!enabled && attempt == 0) || status == StartupStatus.Ready) return@LaunchedEffect
        status = StartupStatus.Recovering
        status = attemptStartupRecovery(run) { AppLogger.warn(job.issue, it) }
    }
    return StartupRecovery(status) {
        if (status == StartupStatus.Failed) attempt++
    }
}

@Composable
internal fun StartupRecoveryBanner(job: StartupJob, recovery: StartupRecovery) {
    if (recovery.status != StartupStatus.Failed) return
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(job.issue, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = recovery.retry, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { ActionLabel(appStringResource(R.string.setup_retry)) }
        }
    }
}

@Composable
internal fun StartupErrorView(restart: () -> Unit) {
    val focus = remember { FocusRequester() }
    val television = usesTelevisionLayout()
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(appStringResource(R.string.app_text_nuvora_couldnt_start), style = MaterialTheme.typography.headlineSmall)
                Text(appStringResource(R.string.app_text_try_restarting_the_app))
                TextButton(onClick = restart, modifier = Modifier.focusRequester(focus).tvFocusHighlight(verticalInset = 4.dp)) {
                    ActionLabel(appStringResource(R.string.ui_restart))
                }
            }
        }
    }
    LaunchedEffect(television) { if (television) focus.requestFocus() }
}
