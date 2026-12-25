package com.devxrohan.nuvora

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

internal fun createCloudBackup(settings: SettingsRepository, providers: ProviderRepository, nuvio: NuvioRepository, addons: AddonRepository): JSONObject {
    val state = settings.settings.value
    return JSONObject().put("version", 1)
        .put("settings", JSONObject()
            .put("audioLanguage", state.audioLanguage)
            .put("subtitleLanguage", state.subtitleLanguage).put("subtitlesOff", state.subtitlesOff)
            .put("wifiQuality", state.wifiQuality.name).put("mobileQuality", state.mobileQuality.name)
            .put("exploreLanguage", state.exploreLanguage).put("homeRowOrder", JSONArray(state.homeRowOrder))
            .put("hiddenHomeRows", JSONArray(state.hiddenHomeRows)).put("extraHomeRows", JSONArray(state.extraHomeRows))
            .put("homeCards", state.homeCards.json()).put("showCatalogQuality", state.showCatalogQuality)
            .put("personalizedHome", state.personalizedHome)
            .put("continueWatchingCover", state.continueWatchingCover).put("smartDownloads", state.smartDownloads))
        .put("repositories", JSONArray(providers.repositories.value.map { it.url }))
        .put("plugins", JSONArray(providers.installed.value.map {
            JSONObject().put("repository", it.metadata.repository).put("internalName", it.metadata.internalName)
        }))
        .put("nuvio", JSONArray(nuvio.repositories.value.map { it.url }))
        .put("addons", JSONArray(addons.installed.value.filter { it.enabled }.map { it.address }))
}

internal suspend fun restoreCloudBackup(data: JSONObject, settings: SettingsRepository, providers: ProviderRepository, nuvio: NuvioRepository, addons: AddonRepository) {
    require(data.optInt("version") == 1)
    val prefs = data.optJSONObject("settings")
    if (prefs != null) {
        // The display language belongs to the device and is selected locally.
        prefs.text("audioLanguage")?.let(settings::setAudioLanguage)
        prefs.text("subtitleLanguage")?.let(settings::setSubtitleLanguage)
        if (prefs.has("subtitlesOff")) settings.setSubtitlesOff(prefs.optBoolean("subtitlesOff"))
        QualityPreference.entries.firstOrNull { it.name == prefs.text("wifiQuality") }?.let(settings::setWifiQuality)
        QualityPreference.entries.firstOrNull { it.name == prefs.text("mobileQuality") }?.let(settings::setMobileQuality)
        prefs.text("exploreLanguage")?.let(settings::setExploreLanguage)
        settings.setHomeRows(prefs.backupStrings("homeRowOrder"), prefs.backupStrings("hiddenHomeRows").toSet())
        settings.setExtraHomeRows(prefs.backupStrings("extraHomeRows").toSet())
        prefs.optJSONObject("homeCards")?.let { settings.setHomeCards(readHomeCardPreferences(it.toString())) }
        if (prefs.has("showCatalogQuality")) settings.setShowCatalogQuality(prefs.optBoolean("showCatalogQuality"))
        if (prefs.has("personalizedHome")) settings.setPersonalizedHome(prefs.optBoolean("personalizedHome"))
        if (prefs.has("continueWatchingCover")) settings.setContinueWatchingCover(prefs.optBoolean("continueWatchingCover"))
        if (prefs.has("smartDownloads")) settings.setSmartDownloads(prefs.optBoolean("smartDownloads"))
    }
    var failed = 0
    suspend fun attempt(block: suspend () -> Unit) {
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed++ }
    }
    data.backupStrings("repositories").take(60).forEach { address ->
        if (providers.repositories.value.none { it.url == address }) attempt { providers.addRepository(address) }
    }
    data.objects("plugins").take(200).forEach { remote ->
        val repo = remote.text("repository")
        val name = remote.text("internalName")
        if (providers.installed.value.none { it.metadata.repository == repo && it.metadata.internalName == name }) {
            val entry = providers.repositories.value.firstOrNull { it.url == repo }?.entries?.firstOrNull { it.internalName == name }
            if (entry != null) attempt { providers.install(entry) } else failed++
        }
    }
    data.backupStrings("nuvio").take(60).forEach { address ->
        if (nuvio.repositories.value.none { it.url == address }) attempt { nuvio.install(address) }
    }
    data.backupStrings("addons").take(100).forEach { address ->
        if (addons.installed.value.none { it.address == address }) attempt { addons.install(address) }
    }
    if (failed > 0) error("Settings restored, but $failed extensions could not be installed.")
}

private fun JSONObject.backupStrings(key: String): List<String> = optJSONArray(key)?.let { values ->
    (0 until values.length()).mapNotNull { (values.opt(it) as? String)?.takeIf(String::isNotBlank) }
}.orEmpty()
