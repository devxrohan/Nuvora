package com.devxrohan.nuvora

import android.content.res.AssetManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONArray

internal data class SetupRepository(
    val name: String,
    val url: String,
    val plugins: Set<String>,
    val icon: String?,
    val previews: List<SetupExtensionPreview>,
)

internal data class SetupExtensionPreview(val name: String, val icon: String)

internal fun setupRepositories(assets: AssetManager): List<SetupRepository> {
    val list = assets.open("setup-repositories.json").bufferedReader().use { JSONArray(it.readText()) }
    return List(list.length()) { index ->
        val repository = list.getJSONObject(index)
        val plugins = repository.getJSONArray("plugins")
        val previews = repository.getJSONArray("previews")
        SetupRepository(
            repository.getString("name"), repository.getString("url"),
            List(plugins.length(), plugins::getString).toSet(), repository.text("icon"),
            List(previews.length()) { previewIndex ->
                val preview = previews.getJSONObject(previewIndex)
                SetupExtensionPreview(preview.getString("name"), preview.getString("url"))
            },
        )
    }
}

internal suspend fun downloadSetupRepository(
    store: ProviderRepository,
    preset: SetupRepository,
    installed: Set<String>,
    onProgress: (Int, Int, String) -> Unit,
): Int {
    val repository = store.addRepository(preset.url)
    val pending = preset.plugins - installed
    val entries = repository.entries.filter { it.internalName in pending }.distinctBy(PluginEntry::internalName)
    var failures = pending.size - entries.size
    entries.forEachIndexed { index, plugin ->
        onProgress(index + 1, entries.size, plugin.name)
        try {
            store.install(plugin)
            val loaded = store.installed.value.firstOrNull { it.metadata.identity == plugin.identity }
            if (loaded?.error != null) store.uninstall(loaded)
            if (loaded == null || loaded.error != null) failures++
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failures++
        }
    }
    return failures
}

@Composable
internal fun SetupRepositoryCard(
    preset: SetupRepository, artwork: TmdbService, complete: Boolean, enabled: Boolean, status: String?, download: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProviderBadge(preset.name, preset.icon, artwork, Modifier.size(42.dp))
                Column(Modifier.weight(1f)) {
                    Text(preset.name, style = MaterialTheme.typography.titleMedium)
                    Text(status ?: appStringResource(R.string.setup_extension_count_format, preset.plugins.size, appStringResource(R.string.setup_extension_count)), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                preset.previews.forEach { preview ->
                    ProviderBadge(preview.name, preview.icon, artwork,
                        Modifier.size(27.dp).semantics { contentDescription = preview.name })
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = download, enabled = enabled && !complete, modifier = Modifier.tvFocusHighlight()) {
                    Text(when {
                        complete -> appStringResource(R.string.setup_installed)
                        enabled && status != null -> appStringResource(R.string.setup_retry)
                        else -> appStringResource(R.string.setup_download)
                    })
                }
            }
        }
    }
}
