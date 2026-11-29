package com.devxrohan.nuvora

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal enum class SourceReachability(val label: String) {
    Reached("Reached"), NoRanges("Seeking may be limited"), NotVideo("Web page"), Unreachable("Unreachable"),
    Verification("Verification required"), Blocked("Access blocked"), Encrypted("Encrypted media"),
}

internal enum class SourceCheckClass { Answers, Gone, Busy, Network }
internal enum class SourceNetworkFault { Dns, Refused, Unreachable, Timeout, Tls, Socket, Other }
internal data class PlaybackSourceCheck(
    val kind: SourceCheckClass,
    val reachability: SourceReachability,
    val status: Int? = null,
    val fault: SourceNetworkFault? = null,
    val retryAfterMs: Long? = null,
    val access: SourceAccess? = null,
    val site: String? = null,
)

internal fun sourceCheckClass(status: Int): SourceCheckClass = when {
    status < 400 || status == 416 -> SourceCheckClass.Answers
    status == 408 || status == 429 || status >= 500 -> SourceCheckClass.Busy
    else -> SourceCheckClass.Gone
}

internal fun sourceRetryAfter(header: String?, nowMs: Long): Long? {
    val text = header?.trim()?.takeIf(String::isNotEmpty) ?: return null
    text.toLongOrNull()?.let { seconds ->
        return seconds.takeIf { it > 0 }?.coerceAtMost(Long.MAX_VALUE / 1000)?.times(1000)
    }
    return try {
        val date = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        (date.toEpochMilli() - nowMs).takeIf { it > 0 }
    } catch (_: DateTimeParseException) { null }
}

internal object PlaybackSourceChecker {
    private val client = AppNetwork.builder()
        .callTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun check(stream: StreamResult): PlaybackSourceCheck? {
        if (isTorrentAddress(stream.url)) return null
        if (stream.appLocalMedia || !stream.isUnencrypted()) return null
        val url = stream.url.toHttpUrlOrNull()?.takeIf {
            it.username.isEmpty() && it.password.isEmpty() &&
                it.host !in setOf("localhost", "127.0.0.1", "::1")
        } ?: return null
        val request = Request.Builder().url(url).apply {
            for ((key, value) in stream.headers.withDefaultMediaUserAgent()) {
                if (key.equals("Range", ignoreCase = true) || key.equals("Accept-Encoding", ignoreCase = true)) continue
                try { header(key, value) } catch (_: IllegalArgumentException) { }
            }
            header("Range", "bytes=0-${SourceProbeBytes - 1}")
            header("Accept-Encoding", "identity")
        }.build()
        return try {
            val result = client.read(request) { response ->
                val code = response.code
                if (code in 300..399) return@read null
                val kind = sourceCheckClass(code)
                val type = response.header("Content-Type")
                val server = response.header("Server")
                val explicit = sourceAccessFromHeaders { name -> response.header(name) }
                val mp4 = type?.substringBefore(';')?.trim().equals("video/mp4", true) ||
                    type?.substringBefore(';')?.trim().equals("audio/mp4", true)
                val bytes = if (explicit == null && code != 416 &&
                    (kind == SourceCheckClass.Answers && (mayBeSourcePage(type) || mp4) || shouldInspectAccessPage(code, type, server))) {
                    val body = response.body.source()
                    body.request(SourceProbeBytes)
                    body.readByteArray(minOf(SourceProbeBytes, body.buffer.size))
                } else byteArrayOf()
                val access = explicit ?: sourceAccessFromBody(code, server, type, bytes)
                if (access != null) {
                    val reach = if (access == SourceAccess.Verification) SourceReachability.Verification else SourceReachability.Blocked
                    return@read PlaybackSourceCheck(SourceCheckClass.Gone, reach, code, access = access, site = sourceSite(url))
                }
                val reachability = if (kind == SourceCheckClass.Answers) {
                    classifyMediaAnswer(url, type, code, response.header("Content-Range"), response.header("Accept-Ranges"), bytes)
                } else SourceReachability.Unreachable
                if (reachability == SourceReachability.Encrypted) {
                    return@read PlaybackSourceCheck(SourceCheckClass.Gone, reachability, code)
                }
                PlaybackSourceCheck(
                    kind, reachability, code,
                    retryAfterMs = if (kind == SourceCheckClass.Busy)
                        sourceRetryAfter(response.header("Retry-After"), System.currentTimeMillis()) else null,
                )
            } ?: return null
            if (result.access != null || result.reachability == SourceReachability.Encrypted || result.kind != SourceCheckClass.Gone || result.status in setOf(401, 403, 404, 410)) return result
            client.read(request.newBuilder().removeHeader("Range").head().build()) { head ->
                if (head.isSuccessful) PlaybackSourceCheck(SourceCheckClass.Answers, SourceReachability.Reached, head.code)
                else result
            }
        } catch (error: IOException) {
            val fault = when (error) {
                is UnknownHostException -> SourceNetworkFault.Dns
                is NoRouteToHostException -> SourceNetworkFault.Unreachable
                is ConnectException -> SourceNetworkFault.Refused
                is InterruptedIOException -> SourceNetworkFault.Timeout
                is SSLException -> SourceNetworkFault.Tls
                is SocketException -> SourceNetworkFault.Socket
                else -> SourceNetworkFault.Other
            }
            PlaybackSourceCheck(SourceCheckClass.Network, SourceReachability.Unreachable, fault = fault)
        }
    }
}
