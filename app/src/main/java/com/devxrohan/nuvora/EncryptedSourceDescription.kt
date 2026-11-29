package com.devxrohan.nuvora

import androidx.media3.common.C
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun encryptedSourceDescription(stream: StreamResult): String = when {
    stream.drmScheme.equals("widevine", true) || stream.drmScheme == C.WIDEVINE_UUID.toString() -> "Requires Widevine"
    stream.drmScheme.equals("playready", true) || stream.drmScheme == C.PLAYREADY_UUID.toString() -> "Requires PlayReady"
    stream.drmScheme.equals("clearkey", true) || stream.drmScheme == C.CLEARKEY_UUID.toString() -> "Requires ClearKey metadata"
    else -> "Requires DRM playback metadata"
}

private enum class LicenseScheme(val identifier: String, val uuid: UUID) {
    Widevine("widevine", C.WIDEVINE_UUID),
    PlayReady("playready", C.PLAYREADY_UUID),
    ClearKey("clearkey", C.CLEARKEY_UUID),
}

internal class PlaybackLicense(
    val scheme: UUID,
    val endpoint: String?,
    val headers: Map<String, String>,
    val keyRequestParameters: Map<String, String>,
    val localResponse: ByteArray? = null,
)

internal fun StreamResult.playbackLicense(): PlaybackLicense? {
    if (appLocalMedia) return null
    val scheme = LicenseScheme.entries.firstOrNull {
        drmScheme.equals(it.identifier, true) || drmScheme.equals(it.uuid.toString(), true)
    } ?: return null
    val media = publicExtensionPage(url)?.takeIf { it.isHttps } ?: return null
    if (scheme == LicenseScheme.ClearKey) {
        // The extension supplies the license data, just as in the upstream local callback.
        val kid = drmKid?.takeIf(String::isNotBlank) ?: return null
        val key = drmKey?.takeIf(String::isNotBlank) ?: return null
        val jwk = JSONObject().put("kty", drmKeyType?.takeIf(String::isNotBlank) ?: "oct")
            .put("k", key).put("kid", kid)
        val response = JSONObject().put("keys", JSONArray().put(jwk)).put("type", "temporary")
        return PlaybackLicense(scheme.uuid, null, emptyMap(), drmKeyRequestParameters,
            response.toString().toByteArray(Charsets.UTF_8))
    }
    val endpoint = if (licenseUrl == null) null
        else publicExtensionPage(licenseUrl)?.takeIf { it.isHttps } ?: return null
    val sameOrigin = endpoint != null && media.host == endpoint.host && media.port == endpoint.port
    val headers = if (sameOrigin) validDownloadHeaders(this).filterKeys {
        it.equals("Authorization", true) || it.equals("Cookie", true) || it.equals("Referer", true) ||
            it.equals("User-Agent", true) || it.equals("Origin", true)
    } else emptyMap()
    return PlaybackLicense(scheme.uuid, endpoint?.toString(), headers, drmKeyRequestParameters)
}

internal fun StreamResult.canPlayInApp(): Boolean = isUnencrypted() || playbackLicense() != null
