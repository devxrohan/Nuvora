package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

internal class AppNotices {
    internal val host = SnackbarHostState()
    private val queued = Channel<String>(3, BufferOverflow.DROP_OLDEST)

    fun show(message: String) {
        message.trim().takeIf(String::isNotEmpty)?.take(320)?.let { queued.trySend(it) }
    }

    suspend fun display() {
        for (message in queued) withTimeoutOrNull(3_500L) { host.showSnackbar(message) }
    }
}

internal val LocalAppNotices = staticCompositionLocalOf<AppNotices> { error("Missing app notices") }

@Composable
internal fun AppNoticeOverlay(notices: AppNotices, wide: Boolean, bottomSpace: Dp = 0.dp) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = if (wide) 24.dp else 16.dp).padding(bottom = bottomSpace),
        contentAlignment = if (wide) Alignment.BottomEnd else Alignment.BottomCenter,
    ) {
        SnackbarHost(notices.host, Modifier.widthIn(max = 420.dp)) { entry ->
            Snackbar(entry)
        }
    }
}
