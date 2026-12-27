package com.devxrohan.nuvora

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun KeepNuvioAccountSynced(settings: SettingsRepository, providers: ProviderRepository, nuvio: NuvioRepository,
                                    addons: AddonRepository, library: LibraryRepository, history: HistoryRepository, catalog: TmdbService) {
    val context = LocalContext.current.applicationContext
    val account = remember(context) { NuvioCloudAccount(context) }
    val session by NuvioCloudAccount.sessionChanges.collectAsState()
    val activity = LocalContext.current.findActivity() as? LifecycleOwner ?: return
    val lifecycle by activity.lifecycle.currentStateFlow.collectAsState()
    val active = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val email = remember(account, session) { account.email() }
    LaunchedEffect(account, session, active) {
        if (email == null || !active) return@LaunchedEffect
        // A newly authenticated account performs its first sync from the account sheet.
        delay(15_000)
        tmdbLookup { providers.restore() }
        val accountId = account.accountId() ?: return@LaunchedEffect
        val checkpoint = context.getSharedPreferences("nuvora_cloud_checkpoint_$accountId", android.content.Context.MODE_PRIVATE)
        var lastLocal: String? = checkpoint.getString("local", null)
        var lastRemote: String? = checkpoint.getString("remote", null)
        val settingsInputs = combine(settings.settings, providers.repositories, providers.installed,
            nuvio.repositories, addons.installed) { _, _, _, _, _ ->
            cloudFingerprint(createCloudBackup(settings, providers, nuvio, addons))
        }
        val cloudRemovals = combine(history.cloudRemovalChanges, library.cloudRemovalChanges, ::Pair)
        var nextSettingsPull = 0L
        var nextViewingPull = 0L
        var settingsKey: String? = null
        var syncedLibrary = library.items.value
        var syncedRemovals = history.cloudRemovalChanges.value to library.cloudRemovalChanges.value
        var lastViewingSync = 0L
        while (account.email() == email) {
            val backup = createCloudBackup(settings, providers, nuvio, addons)
            val backupKey = cloudFingerprint(backup)
            val now = SystemClock.elapsedRealtime()
            if (now >= nextSettingsPull || backupKey != settingsKey) tmdbLookup {
                NuvioCloudAccount.syncRequests.withLock {
                    if (account.email() != email) return@withLock
                    val cloud = account.restoreNuvoraSettings(1)
                    cloud?.optJSONObject("settings")?.remove("language")
                    val localKey = backupKey
                    val cloudKey = cloud?.let(::cloudFingerprint)
                    var appliedKey = backupKey
                    when {
                        cloud != null && cloudKey != lastRemote && (lastLocal == null || localKey == lastLocal) -> {
                            if (cloudKey != localKey) restoreCloudBackup(cloud, settings, providers, nuvio, addons)
                            lastRemote = cloudKey
                            appliedKey = cloudFingerprint(createCloudBackup(settings, providers, nuvio, addons))
                            lastLocal = appliedKey
                        }
                        cloud == null || lastLocal != null && localKey != lastLocal -> {
                            account.saveNuvoraSettings(1, backup)
                            lastRemote = localKey
                            lastLocal = localKey
                        }
                    }
                    checkpoint.edit().putString("local", lastLocal).putString("remote", lastRemote).apply()
                    settingsKey = appliedKey
                    nextSettingsPull = SystemClock.elapsedRealtime() + 5 * 60_000L
                }
            }
            if (nextSettingsPull <= now) {
                settingsKey = backupKey
                nextSettingsPull = now + 60_000L
            }

            val removals = history.cloudRemovalChanges.value to library.cloudRemovalChanges.value
            val localLibrary = library.items.value
            val localLibraryChanged = localLibrary != syncedLibrary
            if (account.email() == email && (now >= nextViewingPull || removals != syncedRemovals ||
                    (localLibraryChanged && now >= lastViewingSync + 15_000L))) {
                tmdbLookup {
                    syncNuvioViewingData(context, account, library, history, catalog, settings.settings.value.tmdbKey,
                        syncHistory = settings.settings.value.recordHistory)
                }
                syncedLibrary = localLibrary
                syncedRemovals = removals
                lastViewingSync = SystemClock.elapsedRealtime()
                nextViewingPull = lastViewingSync + 2 * 60_000L
            }
            val observedLibrary = library.items.value
            val waitUntil = minOf(nextSettingsPull, nextViewingPull,
                if (observedLibrary != syncedLibrary) lastViewingSync + 15_000L else Long.MAX_VALUE)
            withTimeoutOrNull((waitUntil - SystemClock.elapsedRealtime()).coerceAtLeast(1L)) {
                combine(settingsInputs, cloudRemovals, library.items) { key, pending, bookmarks ->
                    key != settingsKey || pending != syncedRemovals ||
                        bookmarks != observedLibrary
                }.first { it }
            }
        }
    }
}

private fun cloudFingerprint(value: JSONObject): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(cloudValue(value).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private fun cloudValue(value: Any?): String = when (value) {
    is JSONObject -> value.keys().asSequence().sorted().joinToString(prefix = "{", postfix = "}") { key ->
        JSONObject.quote(key) + ":" + cloudValue(value.opt(key))
    }
    is JSONArray -> (0 until value.length()).joinToString(prefix = "[", postfix = "]") { cloudValue(value.opt(it)) }
    is String -> JSONObject.quote(value)
    else -> value.toString()
}
