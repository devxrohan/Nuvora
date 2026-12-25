package com.devxrohan.nuvora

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
        while (account.email() == email) {
            val removalRevision = history.cloudRemovalChanges.value
            val libraryRevision = library.cloudRemovalChanges.value
            tmdbLookup {
                NuvioCloudAccount.syncRequests.withLock {
                    if (account.email() != email) return@withLock
                    val cloud = account.restoreNuvoraSettings(1)
                    val local = createCloudBackup(settings, providers, nuvio, addons)
                    cloud?.optJSONObject("settings")?.remove("language")
                    val localKey = cloudFingerprint(local)
                    val cloudKey = cloud?.let(::cloudFingerprint)
                    when {
                        cloud != null && cloudKey != lastRemote && (lastLocal == null || localKey == lastLocal) -> {
                            if (cloudKey != localKey) restoreCloudBackup(cloud, settings, providers, nuvio, addons)
                            lastRemote = cloudKey
                            lastLocal = cloudFingerprint(createCloudBackup(settings, providers, nuvio, addons))
                        }
                        cloud == null || lastLocal != null && localKey != lastLocal -> {
                            account.saveNuvoraSettings(1, local)
                            lastRemote = localKey
                            lastLocal = localKey
                        }
                    }
                    checkpoint.edit().putString("local", lastLocal).putString("remote", lastRemote).apply()
                }
            }
            if (account.email() == email) tmdbLookup {
                syncNuvioViewingData(context, account, library, history, catalog, settings.settings.value.tmdbKey,
                    syncHistory = settings.settings.value.recordHistory)
            }
            withTimeoutOrNull(60_000) {
                combine(history.cloudRemovalChanges, library.cloudRemovalChanges) { historyChange, libraryChange ->
                    historyChange != removalRevision || libraryChange != libraryRevision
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
