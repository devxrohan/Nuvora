package com.devxrohan.nuvora

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

private const val TranslationIssueUrl =
    "https://github.com/devxrohan/Nuvora/issues/new?template=translation.yml"

internal fun openTranslationIssue(context: Context): Boolean =
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TranslationIssueUrl)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

@Composable
internal fun TranslationHelpDialog(close: () -> Unit) {
    val remote = usesTelevisionLayout()
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appStringResource(R.string.community_translate_nuvora)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(appStringResource(R.string.community_open_link_other_device))
                SelectionContainer { Text(TranslationIssueUrl) }
            }
        },
        confirmButton = {
            DialogActionButton(onClick = close, modifier = Modifier.focusRequester(focus)) {
                ActionLabel(appStringResource(R.string.nuvora_close))
            }
            LaunchedEffect(remote) {
                if (remote) {
                    withFrameNanos { }
                    focus.requestFocus()
                }
            }
        },
    )
}
