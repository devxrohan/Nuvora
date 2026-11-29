package com.devxrohan.nuvora

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun trackerVerificationUrl(service: Tracker, value: String): String? {
    val url = value.toHttpUrlOrNull() ?: return null
    val trusted = when (service) {
        Tracker.Trakt -> url.host in setOf("trakt.tv", "www.trakt.tv", "auth.trakt.tv")
        Tracker.Simkl -> url.host in setOf("simkl.com", "www.simkl.com")
    }
    return url.takeIf { trusted && it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }
        ?.toString()
}

internal class TrackerSignInRunner(private val accounts: TrackingAccounts) {
    suspend fun signIn(service: Tracker, input: TrackerCredentials, showCode: (DeviceCode) -> Unit) {
        val credentials = TrackerCredentials(input.clientId.trim(), input.secret.trim())
        val code = accounts.requestCode(service, credentials)
        accounts.saveCredentials(service, credentials)
        showCode(code)
        accounts.authorize(service, credentials, code)
    }
}
