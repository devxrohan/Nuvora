package com.devxrohan.nuvora

import android.view.MotionEvent
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.devxrohan.cs3engine.host.BrokerClock
import kotlinx.coroutines.delay
import okhttp3.HttpUrl

@Composable
internal fun ManualExtensionBrowser(address: HttpUrl, close: () -> Unit, retry: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    val remote = usesTelevisionLayout()
    if (!open) {
        AlertDialog(
            title = { Text(appStringResource(R.string.app_text_provider_verification)) },
            text = { Text(appStringResource(R.string.ui_extra_open_verify_site, address.host)) },
            onDismissRequest = close,
            confirmButton = {
                DialogActionButton(onClick = { open = true }) {
                    ActionLabel(appStringResource(R.string.app_text_open_browser))
                }
            },
            dismissButton = {
                DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_cancel)) }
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
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(address.host, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { browser?.reload() }, enabled = browser != null, modifier = Modifier.tvIconFocus()) {
                        Icon(painterResource(R.drawable.ic_action_refresh), appTranslatedText("Reload page"))
                    }
                    DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_close)) }
                }
                if (failed) Text(appStringResource(R.string.app_text_the_device_could_not_open_its_in_app_browser),
                    Modifier.padding(horizontal = 12.dp))
                AndroidView(
                    factory = { context ->
                        try {
                            WebView(context).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                isVerticalScrollBarEnabled = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.setSupportZoom(!remote)
                                settings.builtInZoomControls = !remote
                                settings.displayZoomControls = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.setSupportMultipleWindows(false)
                                setOnTouchListener { view, event ->
                                    when (event.actionMasked) {
                                        MotionEvent.ACTION_DOWN -> view.parent?.requestDisallowInterceptTouchEvent(true)
                                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
                                    }
                                    false
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                        failed = false
                                    }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (request.isForMainFrame) failed = true
                                    }

                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        if (!request.isForMainFrame) return request.url.scheme != "https"
                                        return publicExtensionPage(request.url.toString())?.host != address.host
                                    }
                                }
                                browser = this
                                loadUrl(address.toString())
                            }
                        } catch (_: Exception) {
                            failed = true
                            android.view.View(context)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onReset = null,
                    onRelease = { browser = null; (it as? WebView)?.destroy() },
                )
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End) {
                    DialogActionButton(onClick = retry, enabled = browser != null) {
                        ActionLabel(appStringResource(R.string.setup_retry))
                    }
                }
            }
        }
    }
}
