package com.devxrohan.nuvora

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class ExtensionInstallKind(val label: Int) {
    CloudStream(R.string.nuvora_cloudstream_extensions),
    Nuvio(R.string.nuvora_nuvio_plugins),
    Stremio(R.string.nuvora_stremio_addons),
    Catalog(R.string.catalog_home_source),
}

internal data class ExtensionInstallLink(val kind: ExtensionInstallKind, val address: String)

internal fun parseExtensionInstallLink(raw: String?): ExtensionInstallLink? {
    if (raw == null || raw.length !in 1..24_576) return null
    val uri = Uri.parse(raw)
    val (kind, address) = when (uri.scheme?.lowercase()) {
        "nuvora" -> {
            if (uri.authority != "install") return null
            val kind = when (uri.path) {
                "/cloudstream" -> ExtensionInstallKind.CloudStream
                "/nuvio" -> ExtensionInstallKind.Nuvio
                "/stremio" -> ExtensionInstallKind.Stremio
                "/catalog" -> ExtensionInstallKind.Catalog
                else -> return null
            }
            kind to (uri.getQueryParameters("url").singleOrNull() ?: return null)
        }
        "cloudstreamrepo" -> ExtensionInstallKind.CloudStream to raw
        "stremio", "nuvio", "nuviorepo" -> {
            val kind = if (uri.scheme.equals("nuviorepo", ignoreCase = true)) ExtensionInstallKind.Nuvio else ExtensionInstallKind.Stremio
            kind to ("https://" + raw.substringAfter("://", ""))
        }
        else -> return null
    }
    val validated = if (kind == ExtensionInstallKind.CloudStream) cloudStreamRepositoryAddress(address)
        else publicExtensionPage(address)?.takeIf { it.fragment == null }?.toString()
    return ExtensionInstallLink(kind, validated ?: return null)
}

@Composable
internal fun ExtensionInstallDialog(
    request: ExtensionInstallLink,
    providers: ProviderRepository,
    nuvio: NuvioRepository,
    addons: AddonRepository,
    settings: SettingsRepository,
    notices: AppNotices,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cancelFocus = remember { FocusRequester() }
    val television = usesTelevisionLayout()
    var installing by remember(request) { mutableStateOf(false) }
    var failed by remember(request) { mutableStateOf(false) }
    val kind = appStringResource(request.kind.label)
    AlertDialog(
        onDismissRequest = { if (!installing) close() },
        title = { Text(appStringResource(R.string.extension_link_install_title, kind)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val url = publicExtensionPage(request.address)
                Text(url?.host ?: request.address, style = MaterialTheme.typography.titleMedium,
                    maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (url != null) Text(url.encodedPath, maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (installing) LinearProgressIndicator()
                if (failed) Text(appStringResource(R.string.extension_link_install_failed),
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            DialogActionButton(enabled = !installing, onClick = {
                installing = true
                failed = false
                scope.launch {
                    try {
                        val name = when (request.kind) {
                            ExtensionInstallKind.CloudStream -> providers.addRepository(request.address).name
                            ExtensionInstallKind.Nuvio -> nuvio.install(request.address).name
                            ExtensionInstallKind.Stremio -> addons.install(request.address).name
                            ExtensionInstallKind.Catalog -> addons.installHomeCatalog(request.address, settings)
                        }
                        notices.show(context.getString(R.string.extension_link_installed, name))
                        close()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        installing = false
                    }
                }
            }) { ActionLabel(appStringResource(if (failed) R.string.setup_retry else R.string.ui_duplicate_add)) }
        },
        dismissButton = {
            DialogActionButton(onClick = close, modifier = Modifier.focusRequester(cancelFocus), enabled = !installing) {
                ActionLabel(appStringResource(R.string.nuvora_cancel))
            }
        },
    )
    LaunchedEffect(television) {
        if (television) {
            withFrameNanos { }
            cancelFocus.requestFocus()
        }
    }
}
