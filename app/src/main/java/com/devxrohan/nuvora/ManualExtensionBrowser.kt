package com.devxrohan.nuvora

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.devxrohan.cs3engine.host.BrokerClock
import kotlinx.coroutines.delay
import okhttp3.HttpUrl

@Composable
internal fun ManualExtensionBrowser(address: HttpUrl, close: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    if (!open) {
        AlertDialog(
            title = { Text(appStringResource(R.string.app_text_provider_verification)) },
            text = { Text("Open ${address.host} to complete the check.") },
            onDismissRequest = close,
            confirmButton = {
                TextButton(onClick = { open = true }, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.app_text_open_browser)) }
            },
            dismissButton = {
                TextButton(onClick = close, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.nuvora_cancel)) }
            },
        )
        return
    }
    LaunchedEffect(address) {
        val clock = BrokerClock.shared
        clock.pause()
        try {
            delay(120_000)
        } finally {
            clock.resume()
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(address.host, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = close, modifier = Modifier.tvFocusHighlight()) { Text(appStringResource(R.string.nuvora_close)) }
                }
                if (failed) {
                    Text(appStringResource(R.string.app_text_the_device_could_not_open_its_in_app_browser), Modifier.padding(16.dp))
                } else AndroidView(
                    factory = { context ->
                        runCatching {
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.setSupportMultipleWindows(false)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        if (!request.isForMainFrame) return request.url.scheme != "https"
                                        val next = publicExtensionPage(request.url.toString())
                                        return next?.host != address.host
                                    }
                                }
                                loadUrl(address.toString())
                            }
                        }.getOrElse {
                            failed = true
                            android.view.View(context)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onReset = null,
                    onRelease = { (it as? WebView)?.destroy() },
                )
            }
        }
    }
}
