package com.devxrohan.nuvora

import android.net.Uri
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

internal const val MegaRepoManifest = "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"
internal const val CommunityRepoIndex = "https://raw.githubusercontent.com/recloudstream/cs-repos/master/repos-db.json"

internal fun isMegaRepoShortcut(value: String): Boolean =
    value.trim().replace(" ", "").equals("megarepo", ignoreCase = true)

private val wrappedCloudStreamRepo = Regex("""^(cloudstreamrepo://|https://cs\.repo/\??)""", RegexOption.IGNORE_CASE)
private val cloudStreamShortcode = Regex("""!?[A-Za-z0-9_-]{1,80}""")
private val refreshTarget = Regex("""(?:^|;)\s*url\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
private val scriptLocation = Regex("""(?:\bwindow\.)?location(?:\.href)?\s*=\s*["']([^"']+)["']""")

internal fun cloudStreamRepositoryAddress(input: String): String? {
    val raw = input.trim()
    if (raw.length !in 1..24_576) return null
    val wrapper = wrappedCloudStreamRepo.find(raw)
    val payload = if (wrapper == null) raw else raw.substring(wrapper.range.last + 1).trim()
    return normalizeCloudStreamAddress(payload) ?: if (wrapper != null) {
        normalizeCloudStreamAddress(Uri.decode(payload))
    } else null
}

private fun normalizeCloudStreamAddress(payload: String): String? {
    if (payload.isBlank()) return null
    if (cloudStreamShortcode.matches(payload)) return payload
    val address = when {
        payload.startsWith("http://", ignoreCase = true) -> "https://" + payload.substring(7)
        payload.startsWith("//") -> "https:" + payload
        "://" !in payload -> "https://" + payload
        else -> payload
    }
    return publicExtensionPage(address)?.takeIf { it.fragment == null }?.toString()
}

internal suspend fun resolveCloudStreamRepository(input: String, client: OkHttpClient): HttpUrl {
    val address = cloudStreamRepositoryAddress(input) ?: throw IOException("Enter a valid repository URL or shortcode")
    if (!cloudStreamShortcode.matches(address)) return checkNotNull(publicExtensionPage(address))

    for (code in listOf(address, address.lowercase()).distinct()) {
        val domain = if (code.startsWith('!')) "py.md" else "cutt.ly"
        val link = HttpUrl.Builder().scheme("https").host(domain).addPathSegment(code.removePrefix("!")).build()
        val destination = client.read(Request.Builder().url(link).build()) { response ->
            when (response.code) {
                in 300..399 -> response.header("Location")
                404, 410 -> null
                429 -> throw IOException("Too many shortcode lookups. Try again in a minute.")
                in 200..299 -> {
                    val source = response.body.source()
                    if (source.request(128L * 1024L + 1L)) return@read null
                    val html = source.readUtf8()
                    val document = Jsoup.parse(html)
                    document.select("meta[http-equiv]").firstNotNullOfOrNull {
                        if (it.attr("http-equiv").equals("refresh", ignoreCase = true))
                            refreshTarget.find(it.attr("content"))?.groupValues?.get(1)
                        else null
                    } ?: scriptLocation.find(html)?.groupValues?.get(1)
                }
                else -> throw IOException("Shortcode service returned HTTP " + response.code)
            }
        }
        val url = destination?.trim()?.trim('\'', '"')?.let(link::resolve) ?: continue
        if (url.host == link.host) continue
        val secure = if (url.isHttps) url else url.newBuilder().scheme("https").build()
        return publicExtensionPage(secure.toString())?.takeIf { it.fragment == null }
            ?: throw IOException("Shortcode did not return a valid HTTPS repository URL")
    }
    throw IOException("Repository shortcode not found")
}
