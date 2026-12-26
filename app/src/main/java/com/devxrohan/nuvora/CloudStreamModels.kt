package com.devxrohan.nuvora

import org.json.JSONObject
import java.io.File

internal data class PluginEntry(val repository: String, val name: String, val internalName: String, val url: String,
    val version: Int, val iconUrl: String? = null, val fileHash: String? = null) {
    val identity get() = "$repository\n$internalName"
    fun json() = JSONObject().put("repository", repository).put("name", name).put("internalName", internalName)
        .put("url", url).put("version", version).put("iconUrl", iconUrl).put("fileHash", fileHash)
}

internal data class ExtensionRepository(
    val name: String,
    val url: String,
    val entries: List<PluginEntry>,
    val refreshError: String? = null,
    val iconUrl: String? = null,
)

internal data class CloudStreamUpdates(val updated: List<String>, val failures: List<String>)
internal data class InstalledPlugin(
    val metadata: PluginEntry,
    val file: File,
    val providers: List<String>,
    val error: String? = null,
    val capabilities: List<ProviderRef> = emptyList(),
    val hasSettings: Boolean = false,
)

internal fun parseInstalledPlugin(entry: PluginEntry, file: File, result: JSONObject): InstalledPlugin {
    val providers = result.optJSONArray("providers")
    val capabilities = if (providers == null) emptyList() else (0 until providers.length()).mapNotNull { index ->
        val value = providers.optJSONObject(index)
        val name = value?.text("name") ?: (providers.opt(index) as? String)?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        ProviderRef(
            name, file, value?.optBoolean("hasMainPage", true) ?: true,
            contentTypes = value?.providerStrings("types").orEmpty().toSet(),
            kinds = value?.providerStrings("types").orEmpty().map(MediaKind::from).toSet(),
            homeSections = value?.providerStrings("sections").orEmpty().distinct(),
            iconUrl = value?.text("iconUrl") ?: entry.iconUrl,
            sequentialHomeDelayMs = value?.number("sequentialHomeDelayMs")?.toLong(),
            language = value?.text("lang"),
        )
    }.distinctBy(ProviderRef::key)
    return InstalledPlugin(entry, file, capabilities.map(ProviderRef::name), capabilities = capabilities,
        hasSettings = result.optBoolean("hasSettings"))
}

internal fun JSONObject.providerStrings(field: String): List<String> {
    val values = optJSONArray(field) ?: return emptyList()
    return (0 until values.length()).mapNotNull { (values.opt(it) as? String)?.takeIf(String::isNotBlank) }
}
