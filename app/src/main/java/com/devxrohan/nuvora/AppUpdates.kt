package com.devxrohan.nuvora

import kotlinx.coroutines.CancellationException
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal sealed interface AppUpdateState {
    data object Checking : AppUpdateState
    data object NotConfigured : AppUpdateState
    data object Current : AppUpdateState
    data object NoRelease : AppUpdateState
    data class Available(val release: GithubRelease) : AppUpdateState
    data class Failed(val reason: String) : AppUpdateState
}

internal object AppUpdates {
    val repository = releaseRepository(BuildConfig.RELEASE_REPOSITORY)
    private val checks = RequestCoalescer<Pair<ReleaseRepository, String>, AppUpdateState>()
    private val client by lazy {
        AppNetwork.builder().followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build()
    }

    fun installedVersion(context: android.content.Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    suspend fun checkAutomatically(context: android.content.Context): GithubRelease? {
        val repo = repository ?: return null
        val prefs = context.getSharedPreferences("release_checks", android.content.Context.MODE_PRIVATE)
        val installed = installedVersion(context)
        val key = "${repo.owner}/${repo.name}:$installed"
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(key, 0L) in 0 until TimeUnit.HOURS.toMillis(6)) return null
        val result = check(repo, installed)
        if (result == AppUpdateState.Current || result is AppUpdateState.Available) {
            prefs.edit().putLong(key, now).apply()
        }
        return (result as? AppUpdateState.Available)?.release
    }

    suspend fun check(repo: ReleaseRepository, installedVersion: String): AppUpdateState =
        checks.await(repo to installedVersion) { fetch(repo, installedVersion) }

    private suspend fun fetch(repo: ReleaseRepository, installedVersion: String): AppUpdateState {
        val current = parseAppVersion(installedVersion)
            ?: return AppUpdateState.Failed("The installed version could not be read.")
        return try {
            val request = Request.Builder().url(repo.api).header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Nuvora-Android")
                .build()
            client.read(request) { response ->
                when (response.code) {
                    404 -> AppUpdateState.NoRelease
                    403, 429 -> AppUpdateState.Failed("GitHub could not process the check. Try again later.")
                    200 -> {
                        val source = response.body.source()
                        if (source.request(256L * 1024 + 1)) throw IOException("Release metadata is too large")
                        val release = parseGithubRelease(JSONObject(source.readUtf8()), repo)
                            ?: return@read AppUpdateState.NoRelease
                        if (release.version > current) AppUpdateState.Available(release) else AppUpdateState.Current
                    }
                    else -> AppUpdateState.Failed("The release feed could not be reached.")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLogger.warn("App update check failed", failure)
            AppUpdateState.Failed("Could not check for app updates. Try again.")
        }
    }
}
