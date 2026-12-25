package com.devxrohan.nuvora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import android.os.SystemClock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaybackVerificationDialog(notice: VerificationNotice, close: () -> Unit, retry: () -> Unit) {
    val checking = notice.result == VerificationResult.Checking
    val canCheck by produceState(SystemClock.elapsedRealtime() >= notice.retryAfter, notice.retryAfter) {
        val remaining = (notice.retryAfter - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        value = remaining == 0L
        if (remaining > 0) {
            delay(remaining)
            value = true
        }
    }
    val focus = remember { FocusRequester() }
    val tv = usesTelevisionLayout()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appStringResource(R.string.app_text_provider_verification)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer { Text(notice.site) }
                Text(when (notice.result) {
                    VerificationResult.AwaitingUser -> appStringResource(R.string.ui_extra_verify_complete_check)
                    VerificationResult.Checking -> appStringResource(R.string.app_text_checking_the_source)
                    VerificationResult.StillRequired -> appStringResource(R.string.ui_extra_verify_still_required)
                    VerificationResult.Blocked -> appStringResource(R.string.ui_extra_verify_access_denied)
                    VerificationResult.Unreachable -> appStringResource(R.string.ui_extra_verify_no_media)
                    VerificationResult.Ready -> appStringResource(R.string.ui_extra_verify_retry_playback)
                })
                if (checking) LinearProgressIndicator()
            }
        },
        confirmButton = {
            val enabled = canCheck && !checking && notice.result !in setOf(VerificationResult.Blocked, VerificationResult.Ready)
            DialogActionButton(onClick = retry, enabled = enabled, modifier = Modifier.focusRequester(focus)) {
                ActionLabel(appStringResource(R.string.app_text_check_source))
            }
            LaunchedEffect(tv, enabled) {
                if (tv && enabled) {
                    withFrameNanos { }
                    focus.requestFocus()
                }
            }
        },
        dismissButton = { DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
    )
}
