package com.devxrohan.nuvora

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin

@Composable
internal fun ReleaseNotes(release: GithubRelease) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val markwon = remember(context, colors, density, release.page) {
        Markwon.builder(context)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(context))
            .usePlugin(TaskListPlugin.create(colors.primary.toArgb(), colors.outline.toArgb(), colors.onPrimary.toArgb()))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.blockMargin(with(density) { 24.dp.roundToPx() })
                        .headingBreakHeight(with(density) { 1.dp.roundToPx() })
                        .headingBreakColor(colors.outlineVariant.toArgb())
                        .linkColor(colors.primary.toArgb())
                }

                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.linkResolver { view, destination ->
                        val link = release.page.resolve(destination)?.takeIf { it.isHttps } ?: return@linkResolver
                        try {
                            view.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.toString())))
                        } catch (_: ActivityNotFoundException) {
                            // Release notes remain available even on devices without a browser.
                        }
                    }
                }
            })
            .build()
    }
    val content = remember(markwon, release.notes) { markwon.toMarkdown(release.notes) }
    AndroidView(
        factory = { TextView(it).apply { includeFontPadding = false } },
        modifier = Modifier.fillMaxWidth(),
        update = { view ->
            view.setTextColor(colors.onSurface.toArgb())
            view.textSize = 14f
            if (view.tag !== content) {
                markwon.setParsedMarkdown(view, content)
                view.tag = content
            }
        },
    )
}
