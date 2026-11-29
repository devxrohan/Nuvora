package com.devxrohan.nuvora

import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal fun canRelayDirectSource(stream: StreamResult): Boolean {
    val url = publicExtensionPage(stream.url) ?: return false
    return stream.isUnencrypted() && !stream.appLocalMedia && !isTorrentAddress(stream.url) &&
        !url.looksLikeHls() && !url.looksLikeDash() && stream.headers.isNotEmpty()
}

internal fun needsDirectPlaybackRelay(stream: StreamResult): Boolean =
    (canRelayDirectSource(stream) || canRelayAdaptiveSource(stream)) && validDownloadHeaders(stream).keys.any { name ->
        !name.equals("User-Agent", true) && !name.equals("Referer", true)
    }

internal fun StreamResult.adaptiveMimeType(): String? {
    val address = url.toHttpUrlOrNull()
    return when {
        streamType.equals("DASH", true) || address?.looksLikeDash() == true -> "application/dash+xml"
        streamType.equals("M3U8", true) || streamType.equals("HLS", true) || address?.looksLikeHls() == true -> "application/x-mpegURL"
        else -> null
    }
}

internal fun canRelayAdaptiveSource(stream: StreamResult): Boolean {
    if (publicExtensionPage(stream.url) == null) return false
    return stream.isUnencrypted() && !stream.appLocalMedia && stream.adaptiveMimeType() != null
}

internal data class RelayRequest(val head: Boolean, val range: String?, val target: String = "")

private val singleRange = Regex("bytes=(?:[0-9]{1,19}-[0-9]{0,19}|-[0-9]{1,19})")

internal fun relayRequest(line: String, headers: Map<String, String>, path: String, port: Int, children: Boolean = false): RelayRequest? {
    if (headers["host"] != "127.0.0.1:$port" ||
        headers.keys.any { it in setOf("origin", "sec-fetch-site", "transfer-encoding", "content-length") }) return null
    val parts = line.split(' ')
    if (parts.size != 3 || parts[0] !in setOf("GET", "HEAD") ||
        (if (children) !parts[1].startsWith("$path/") else parts[1] != path) ||
        parts[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return null
    val range = headers["range"]
    if (range != null && !singleRange.matches(range)) return null
    return RelayRequest(parts[0] == "HEAD", range, parts[1])
}

internal class LocalPlaybackRelay(context: android.content.Context, stream: StreamResult, cacheSegments: Boolean) : Closeable {
    private val upstream = requireNotNull(publicExtensionPage(stream.url))
    private val adaptive = canRelayAdaptiveSource(stream)
    private val upstreamMime = stream.adaptiveMimeType()
    private val upstreamHeaders = validDownloadHeaders(stream)
    private val segmentClient = if (cacheSegments && adaptive && upstreamHeaders.keys.none { name ->
        !name.equals("User-Agent", true) && !name.equals("Referer", true)
    }) cachedClient(context) else client
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<okhttp3.Call>()
    private val workers = ThreadPoolExecutor(0, if (adaptive) 6 else 2, 20L, TimeUnit.SECONDS, SynchronousQueue())
    private val token = ByteArray(24).also(SecureRandom()::nextBytes)
    private val path = "/media/" + Base64.getUrlEncoder().withoutPadding().encodeToString(token)
    private val localRoot = "http://127.0.0.1:" + server.localPort + path
    val url = if (adaptive) localUrl(upstream) else localRoot

    private fun localUrl(target: HttpUrl): String =
        localRoot + target.encodedPath + (target.encodedQuery?.let { "?$it" } ?: "")

    private fun targetOf(request: RelayRequest): HttpUrl {
        if (!adaptive) return upstream
        val target = request.target.removePrefix(path)
        return upstream.newBuilder().encodedPath(target.substringBefore('?'))
            .encodedQuery(target.substringAfter('?', "").takeIf { '?' in target }).build()
    }

    private fun rewriteAddress(base: HttpUrl, value: String): String {
        if (value.contains('$') || value.startsWith("data:", ignoreCase = true)) return value
        val resolved = base.resolve(value) ?: return value
        if (resolved.scheme != upstream.scheme || resolved.host != upstream.host || resolved.port != upstream.port) return value
        return localUrl(resolved)
    }

    init {
        Thread(::listen, "Nuvora media relay").apply { isDaemon = true }.start()
    }

    private fun listen() {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: java.io.IOException) { break }
            sockets.add(socket)
            try {
                workers.execute {
                    try { socket.use(::handle) }
                    catch (_: java.io.IOException) { }
                    catch (_: IllegalArgumentException) { AppLogger.warn("Playback relay rejected an invalid request") }
                    finally { sockets.remove(socket) }
                }
            } catch (_: RejectedExecutionException) {
                sockets.remove(socket)
                runCatching(socket::close)
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 1500
        val input = BufferedInputStream(socket.getInputStream())
        val line = readLine(input) ?: return
        val headers = linkedMapOf<String, String>()
        var ended = false
        repeat(24) {
            if (ended) return@repeat
            val header = readLine(input) ?: return
            if (header.isEmpty()) {
                ended = true
            } else {
                val key = header.substringBefore(':').lowercase()
                if (':' !in header || !key.matches(Regex("[a-z0-9-]+")) ||
                    headers.put(key, header.substringAfter(':').trim()) != null) return
            }
        }
        val request = if (ended) relayRequest(line, headers, path, server.localPort, children = adaptive) else null
        val out = socket.getOutputStream()
        if (request == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val target = targetOf(request)
        val manifest = adaptive && (target.looksLikeHls() || target.looksLikeDash() || target == upstream && upstreamMime != null)
        val transport = if (!manifest && !request.head && request.range == null && target != upstream) segmentClient else client
        val call = transport.newCall(Request.Builder().url(target).apply {
            upstreamHeaders.forEach { (name, value) -> header(name, value) }
            header("Accept-Encoding", "identity")
            if (!manifest) request.range?.let { header("Range", it) }
            if (request.head) head()
        }.build())
        calls.add(call)
        try {
            if (server.isClosed) return
            call.execute().use { response ->
                val status = when (response.code) {
                    200 -> "200 OK"
                    206 -> "206 Partial Content"
                    416 -> "416 Range Not Satisfiable"
                    else -> null
                }
                val type = response.header("Content-Type")?.substringBefore(';')?.trim()
                val encoded = response.header("Content-Encoding")?.equals("identity", true) == false
                val adaptiveMedia = adaptive && (manifest || type?.lowercase() in adaptiveTypes)
                if (status == null || encoded || sourceAccessFromHeaders { response.header(it) } != null ||
                    response.code != 416 && !adaptiveMedia && type != null && !type.startsWith("video/", true) &&
                    !type.startsWith("audio/", true) && !type.equals("application/octet-stream", true)) {
                    out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    return
                }
                if (manifest && !request.head && response.code == 200) {
                    val body = response.body.source()
                    if (body.request(2L * 1024 * 1024 + 1)) return
                    val original = body.readUtf8()
                    val hls = target.looksLikeHls() || target == upstream && upstreamMime == "application/x-mpegURL"
                    if (hls && !original.trimStart().startsWith("#EXTM3U") ||
                        !hls && !original.contains("<MPD", ignoreCase = true)) return
                    val playlist = if (hls) original.lineSequence().joinToString("\n") { line ->
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) line
                        else if (trimmed.startsWith('#')) hlsUri.replace(line) { match ->
                            "URI=\"" + rewriteAddress(target, match.groupValues[1]) + "\""
                        }
                        else rewriteAddress(target, trimmed)
                    } else dashRoot.replace(original) { match ->
                        val replacement = rewriteAddress(target, match.groupValues[2].replace("&amp;", "&"))
                        match.groupValues[1] + replacement.replace("&", "&amp;")
                    }
                    val data = playlist.toByteArray(Charsets.UTF_8)
                    val mime = if (hls) "application/vnd.apple.mpegurl" else "application/dash+xml"
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(data)
                    return
                }
                val head = buildString {
                    append("HTTP/1.1 ").append(status).append("\r\nConnection: close\r\nCache-Control: no-store\r\n")
                    for (key in listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")) {
                        val value = response.header(key) ?: continue
                        if (value.length <= 256 && value.all { it in ' '..'~' }) {
                            append(key).append(": ").append(value).append("\r\n")
                        }
                    }
                    append("\r\n")
                }
                out.write(head.toByteArray(Charsets.US_ASCII))
                if (!request.head) response.body.byteStream().copyTo(out, 32 * 1024)
                out.flush()
            }
        } finally {
            calls.remove(call)
        }
    }

    override fun close() {
        runCatching(server::close)
        calls.forEach { it.cancel() }
        workers.shutdownNow()
        sockets.forEach { runCatching(it::close) }
    }

    companion object {
        private val adaptiveTypes = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml",
            "application/mp4", "application/ttml+xml", "text/vtt", "binary/octet-stream")
        private val hlsUri = Regex("""URI="([^"]+)"""")
        private val dashRoot = Regex("""(<BaseURL(?:\s[^>]*)?>|(?:media|initialization|sourceURL)=")(https?://[^"<]+|/[^"<]+)""")
        private val client by lazy {
            AppNetwork.builder().dns { host ->
                AppNetwork.lookup(host).takeIf { it.isNotEmpty() && it.all(::isPublicBrowserAddress) }
                    ?: throw UnknownHostException("Non-public media address")
            }.proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS).build()
        }

        @Volatile private var sharedSegmentClient: okhttp3.OkHttpClient? = null

        fun cacheBytes(context: android.content.Context): Long = cachedClient(context).cache?.size() ?: 0L

        fun clearVideoCache(context: android.content.Context) {
            cachedClient(context).cache?.evictAll()
        }

        private fun cachedClient(context: android.content.Context): okhttp3.OkHttpClient =
            sharedSegmentClient ?: synchronized(this) {
                sharedSegmentClient ?: client.newBuilder()
                    .cache(okhttp3.Cache(java.io.File(context.cacheDir, "playback-segments"), 128L * 1024 * 1024))
                    .addNetworkInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        val contentType = response.header("Content-Type").orEmpty().substringBefore(';').lowercase()
                        val size = response.header("Content-Length")?.toLongOrNull()
                        val cacheable = response.code == 200 && response.header("Set-Cookie") == null &&
                            size != null && size in 1..(24L * 1024 * 1024) &&
                            (contentType.startsWith("video/") || contentType.startsWith("audio/") ||
                                contentType in setOf("application/mp4", "application/octet-stream", "binary/octet-stream"))
                        if (cacheable) response else response.newBuilder().header("Cache-Control", "no-store").build()
                    }.build().also { sharedSegmentClient = it }
            }

        private fun readLine(input: InputStream): String? {
            val line = StringBuilder()
            repeat(2048) {
                when (val char = input.read()) {
                    13 -> return if (input.read() == 10) line.toString() else null
                    in 32..126 -> line.append(char.toChar())
                    else -> return null
                }
            }
            return null
        }
    }
}

internal fun canTryMedia3(stream: StreamResult): Boolean {
    if (!stream.isUnencrypted()) return false
    val url = stream.url
    return stream.appLocalMedia || isTorrentAddress(url) || url.startsWith('/') ||
        url.startsWith("file:", ignoreCase = true) || url.startsWith("content:", ignoreCase = true) ||
        url.toHttpUrlOrNull() != null
}

internal fun StreamResult.hasDeclaredPlayableFormat(): Boolean {
    val address = publicExtensionPage(url) ?: return false
    return adaptiveMimeType() != null ||
        address.encodedPath.substringAfterLast('.').lowercase() in setOf("mp4", "m4v", "mkv", "webm", "ts")
}
