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

private const val TranslationTemplateChooserUrl =
    "https://github.com/devxrohan/Nuvora/issues/new/choose"

private val translationIssue = Uri.parse("https://github.com/devxrohan/Nuvora/issues/new")
    .buildUpon()
    .appendQueryParameter("title", "[Translation] ")
    .appendQueryParameter("body", """
        ### Language and region

        ### Screen or setting

        ### Current wording

        ### Suggested wording and explanation

        ### App version, device and screenshot (optional)
    """.trimIndent())
    .build()

internal fun openTranslationIssue(context: Context): Boolean =
    try {
        val browser = Intent(Intent.ACTION_VIEW, translationIssue).apply {
            selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
        }
        context.startActivity(browser)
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
                SelectionContainer { Text(TranslationTemplateChooserUrl) }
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
