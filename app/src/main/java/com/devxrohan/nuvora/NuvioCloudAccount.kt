package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal data class NuvioAccountProfile(val name: String?, val avatarUrl: String?, val avatarColor: String? = null)

internal class NuvioCloudAccount(context: Context) {
    companion object {
        val sessionChanges = kotlinx.coroutines.flow.MutableStateFlow(0)
        val syncRequests = Mutex()
        val viewingSyncRequests = Mutex()
        private val sessionMutex = Mutex()
    }
    private val store = TrackerTokenStore(context.applicationContext)
    private val client = AppNetwork.builder().followRedirects(false).followSslRedirects(false).build()
    private val mutex = sessionMutex
    private var publicKey: String? = null
    private val base = "https://api.nuvio.tv"
    private val jsonType = "application/json".toMediaType()
    private fun stored() = store.read("nuvio_cloud_session")?.let { JSONObject(it) }
    fun email(): String? = stored()?.optJSONObject("user")?.text("email")
    fun accountProfile(): NuvioAccountProfile {
        val metadata = stored()?.optJSONObject("user")?.optJSONObject("user_metadata")
        val name = metadata?.text("full_name") ?: metadata?.text("display_name") ?: metadata?.text("name")
        val avatar = (metadata?.text("avatar_url") ?: metadata?.text("picture"))?.takeIf { it.startsWith("https://") }
        return NuvioAccountProfile(name, avatar)
    }

    suspend fun primaryProfile(): NuvioAccountProfile {
        val fallback = accountProfile()
        val profiles = readSync("sync_pull_profiles", JSONObject())
        val primary = (0 until profiles.length()).asSequence().mapNotNull(profiles::optJSONObject)
            .firstOrNull { it.number("profile_index") == 1 } ?: return fallback
        return NuvioAccountProfile(
            name = primary.text("name") ?: fallback.name,
            avatarUrl = primary.text("avatar_url")?.takeIf { it.startsWith("https://") } ?: fallback.avatarUrl,
            avatarColor = primary.text("avatar_color_hex"),
        )
    }

    fun signOut() {
        store.write("nuvio_cloud_session", null)
        sessionChanges.value++
    }

    private suspend fun execute(request: Request): String = client.read(request) { response ->
        if (!response.isSuccessful) error("Account service returned HTTP ${response.code}")
        response.body.string()
    }

    private suspend fun key(): String {
        publicKey?.let { return it }
        val discovery = JSONObject(execute(Request.Builder().url("$base/.well-known/nuvio").build()))
        require(discovery.optString("service") == "nuvio")
        val key = discovery.optString("publishable_key")
        require(key.isNotBlank()) { "Account discovery is unavailable" }
        publicKey = key
        return key
    }

    private suspend fun request(path: String, payload: JSONObject? = null, token: String? = null): String {
        val key = key()
        val request = Request.Builder().url("$base$path").header("apikey", key)
        if (token != null) request.header("Authorization", "Bearer $token")
        if (payload != null) request.post(payload.toString().toRequestBody(jsonType))
        return execute(request.build())
    }

    suspend fun signIn(email: String, password: String) = mutex.withLock {
        val session = JSONObject(request("/auth/v1/token?grant_type=password",
            JSONObject().put("email", email.trim()).put("password", password)))
        save(session)
        sessionChanges.value++
    }

    suspend fun createAccount(email: String, password: String): Boolean = mutex.withLock {
        val result = JSONObject(request("/auth/v1/signup",
            JSONObject().put("email", email.trim()).put("password", password)))
        val session = result.optJSONObject("session") ?: result
        if (session.optString("access_token").isBlank() || session.optString("refresh_token").isBlank()) return@withLock false
        save(session)
        sessionChanges.value++
        true
    }

    private fun save(session: JSONObject) {
        require(session.optString("access_token").isNotBlank() && session.optString("refresh_token").isNotBlank())
        session.put("local_expiry_ms", System.currentTimeMillis() + session.optLong("expires_in", 3600L) * 1000)
        store.write("nuvio_cloud_session", session.toString())
    }

    private suspend fun access(): String = mutex.withLock {
        val session = stored() ?: error("Sign in first")
        if (session.optLong("local_expiry_ms") > System.currentTimeMillis() + 60_000) return@withLock session.getString("access_token")
        val renewed = JSONObject(request("/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", session.getString("refresh_token"))))
        check(stored()?.text("refresh_token") == session.text("refresh_token")) { "The account has changed. Sign in again." }
        if (!renewed.has("user")) renewed.put("user", session.optJSONObject("user"))
        save(renewed)
        renewed.getString("access_token")
    }

    fun accountId(): String? = stored()?.optJSONObject("user")?.text("id")
        ?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }

    suspend fun readSync(name: String, data: JSONObject): JSONArray =
        JSONArray(request("/rest/v1/rpc/$name", data, access()))

    suspend fun writeSync(name: String, data: JSONObject) {
        request("/rest/v1/rpc/$name", data, access())
    }

    suspend fun partyCall(name: String, data: JSONObject): JSONObject =
        JSONObject(request("/rest/v1/rpc/watch_party_$name", data, access()))

    suspend fun saveNuvoraSettings(profile: Int, snapshot: JSONObject) {
        request("/rest/v1/rpc/sync_push_profile_settings_blob",
            JSONObject().put("p_profile_id", profile).put("p_platform", "nuvora").put("p_settings_json", snapshot), access())
    }

    suspend fun restoreNuvoraSettings(profile: Int): JSONObject? =
        JSONArray(request("/rest/v1/rpc/sync_pull_profile_settings_blob",
            JSONObject().put("p_profile_id", profile).put("p_platform", "nuvora"), access()))
            .optJSONObject(0)?.optJSONObject("settings_json")

    suspend fun addonUrls(profile: Int): List<String> {
        // The authenticated server applies row-level access controls.
        val rows = JSONArray(request("/rest/v1/addons?select=url,sort_order&profile_id=eq.$profile&enabled=eq.true&order=sort_order.asc", token = access()))
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("url")?.takeIf(String::isNotBlank) }.distinct()
    }
}

internal suspend fun NuvioCloudAccount.syncFromScreen(
    install: suspend (String) -> Unit,
    backup: (() -> JSONObject)?,
    restore: (suspend (JSONObject) -> Unit)?,
    syncViewing: (suspend (NuvioCloudAccount) -> NuvioProgressSync)?,
): String {
    val viewing = if (syncViewing == null) NuvioProgressSync(enabled = false) else tmdbLookup { syncViewing(this) }
    return NuvioCloudAccount.syncRequests.withLock {
        restoreNuvoraSettings(1)?.let { restore?.invoke(it) }
        var failed = 0
        for (url in addonUrls(1)) {
            try { install(url) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed++ }
        }
        backup?.invoke()?.let { saveNuvoraSettings(1, it) }
        when {
            viewing == null -> "Settings synced. Continue Watching could not sync. Try again."
            viewing.shown == 1 -> "Continue Watching synced · 1 title"
            viewing.shown > 1 -> "Continue Watching synced · ${viewing.shown} titles"
            viewing.enabled && viewing.read == 0 -> "No playback progress was found in your Nuvio account."
            viewing.enabled -> "No resumable titles were found in your Nuvio progress."
            failed > 0 -> "$failed add-ons could not be imported."
            else -> "Account sync complete."
        }
    }
}
