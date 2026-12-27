package com.devxrohan.nuvora

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal data class TorrentPlaybackInfo(val hash: String, val files: List<TorrentMediaFile>, val selected: TorrentMediaFile) {
    val url: String get() = torrentVideoUrl(hash, selected.index)
}

internal fun torrentVideoUrl(hash: String, fileIndex: Int): String {
    require(normalizeTorrentInfoHash(hash) == hash && fileIndex >= 0)
    return "$torrentLoopback/stream?link=$hash&index=$fileIndex&play"
}

private const val torrentLoopback = "http://127.0.0.1:8090"
private const val torrentTokenHeader = "X-TorrServer-Token"

internal class TorrentPlaybackSession(context: Context) {
    private val app = context.applicationContext
    private val seekHints = app.getSharedPreferences("torrent_seek_hints", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var binding: EngineConnection? = null
    private var liveHash: String? = null
    private var active: TorrentPlaybackInfo? = null
    private var closed = false

    suspend fun open(stream: StreamResult, requestedFile: Int?, season: Int?, episode: Int?): TorrentPlaybackInfo = lock.withLock {
        check(!closed)
        val current = active
        if (stream.url == currentAddress && current != null && binding?.connected == true) {
            val file = selectTorrentFile(current.files, requestedFile ?: sourceFileIndex, season, episode)
                ?: throw IOException("The selected file is unavailable")
            return@withLock current.copy(selected = file).also { active = it }
        }
        val session = connect()
        releaseCurrent(session)
        val prepared = prepare(stream)
        liveHash = prepared.selection.infoHash
        try {
            val reply = rpc(
                session, "add", prepared.link, timeout = 40_000L,
            ) ?: throw IOException("The torrent engine did not return metadata")
            val status = TorrentStatus.from(reply)
            val hash = prepared.selection.infoHash
            if (status.hash != hash) throw IOException("Torrent metadata did not match the selected source")
            val file = selectTorrentFile(status.files, requestedFile ?: prepared.selection.fileIndex, season, episode)
                ?: throw IOException("No matching video file in this torrent")
            TorrentPlaybackInfo(hash, status.files, file).also {
                active = it
                currentAddress = stream.url
                sourceFileIndex = prepared.selection.fileIndex
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            releaseCurrent(session)
            throw failure
        } finally {
            prepared.file?.delete()
        }
    }

    private var currentAddress: String? = null
    private var sourceFileIndex: Int? = null

    fun saveHint(info: TorrentPlaybackInfo, positionMs: Long, durationMs: Long, bufferedMs: Long?, readerOffset: Long?) {
        val size = info.selected.sizeBytes ?: return
        val cursor = readerOffset?.takeIf { it in 1 until size } ?: return
        val buffered = bufferedMs?.takeIf { it in positionMs..durationMs } ?: return
        if (durationMs <= 0 || positionMs < 15_000L || buffered - positionMs > 60_000L ||
            cursor > size * .98 && positionMs < durationMs * .8) return
        val bytesAhead = ((buffered - positionMs).toDouble() / durationMs * size).toLong()
        val offset = (cursor - bytesAhead).takeIf { it > 0 } ?: return
        val key = hintKey(info)
        val old = seekHints.getString(key, null)?.substringBefore(':')?.toLongOrNull()
        if (old != null && kotlin.math.abs(old - positionMs) < 5_000L) return
        val edit = seekHints.edit().putString(key, "$positionMs:$offset:${System.currentTimeMillis()}")
        val all = seekHints.all
        if (key !in all && all.size >= 96) {
            all.entries.sortedBy { (_, value) -> (value as? String)?.substringAfterLast(':')?.toLongOrNull() ?: 0L }
                .take(all.size - 95).forEach { edit.remove(it.key) }
        }
        edit.apply()
    }

    suspend fun warmSeek(info: TorrentPlaybackInfo, positionMs: Long, durationMs: Long?) {
        val size = info.selected.sizeBytes?.takeIf { it > 256 * 1024 } ?: return
        if (active != info || positionMs < 15_000L) return
        val hint = seekHints.getString(hintKey(info), null)
        val measuredPosition = hint?.substringBefore(':')?.toLongOrNull()
        val measuredOffset = hint?.substringAfter(':')?.substringBefore(':')?.toLongOrNull()
        val estimate = if (measuredPosition != null && kotlin.math.abs(positionMs - measuredPosition) <= 5_000L) measuredOffset
        else durationMs?.takeIf { positionMs < it }?.let { (positionMs.toDouble() / it * size).toLong() }
        val start = estimate?.takeIf { it in 1 until size } ?: return
        val end = minOf(size - 1, start + 128 * 1024 - 1)
        val token = binding?.takeIf { it.connected }?.token ?: return
        val request = Request.Builder().url(info.url)
            .header(torrentTokenHeader, token)
            .header("Range", "bytes=$start-$end")
            .build()
        try {
            localhost.read(request) { response ->
                if (response.code == 206) response.body.source().skip(end - start + 1)
            }
        } catch (_: IOException) {
            // The player still makes its own range request if warming times out.
        }
    }

    private fun hintKey(info: TorrentPlaybackInfo) = "${info.hash}:${info.selected.index}"

    suspend fun status(hash: String): TorrentStatus? {
        val session = binding?.takeIf { it.connected }?.token ?: return null
        if (hash != liveHash) return null
        return try {
            rpc(session, "get", hash, 2_000L)?.let(TorrentStatus::from)
                ?.takeIf { it.hash == hash && hash == liveHash }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        }
    }

    suspend fun release() = lock.withLock {
        val key = binding?.takeIf { it.connected }?.token
        if (key != null) releaseCurrent(key)
    }

    fun close() {
        closed = true
        binding?.let(::unbind)
        binding = null
    }

    private suspend fun releaseCurrent(token: String) {
        val previous = liveHash ?: return
        active = null
        currentAddress = null
        sourceFileIndex = null
        try {
            rpc(token, "rem", previous, 1_500L)
        } catch (_: IOException) {
            // Android stops the worker when the player unbinds.
        }
        liveHash = null
    }

    private suspend fun connect(): String {
        binding?.takeIf { it.connected }?.token?.let { return it }
        binding?.let(::unbind)
        val next = EngineConnection()
        binding = next
        if (!app.bindService(Intent(app, TorrentEngineService::class.java), next, Context.BIND_AUTO_CREATE)) {
            binding = null
            throw IOException("Couldn't bind the torrent engine")
        }
        try {
            return withTimeoutOrNull(7_000L) {
                val token = next.ready.await() ?: throw IOException("The torrent engine stopped")
                repeat(12) {
                    if (verify(token)) {
                        configureCache(token)
                        next.token = token
                        return@withTimeoutOrNull token
                    }
                    delay(180)
                }
                null
            } ?: throw IOException("The torrent engine could not start")
        } finally {
            if (next.token == null && binding === next) {
                unbind(next)
                binding = null
            }
        }
    }

    private fun unbind(connection: EngineConnection) {
        runCatching { app.unbindService(connection) }
    }

    private suspend fun configureCache(token: String) {
        val client = localhost.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
        fun settingsRequest(json: JSONObject) = Request.Builder().url("$torrentLoopback/settings")
            .header(torrentTokenHeader, token).post(json.toString().toRequestBody(jsonType)).build()
        val settings = client.read(settingsRequest(JSONObject().put("action", "get"))) { response ->
            if (!response.isSuccessful) throw IOException("Couldn't read torrent cache settings")
            val text = readLimited(response.body.source(), 64 * 1024)
                ?: throw IOException("Torrent cache settings are too large")
            JSONObject(text)
        }
        val budget = AppCacheLimits.inUse(app).video * CacheMiB
        if (!applyTorrentCachePolicy(settings, budget)) return
        client.read(settingsRequest(JSONObject().put("action", "set").put("sets", settings))) { response ->
            if (!response.isSuccessful) throw IOException("Couldn't apply torrent cache settings")
        }
    }

    private suspend fun verify(token: String): Boolean {
        val body = JSONObject().put("action", "list")
        return try {
            val public = localhost.read(request(body, null)) { it.code }
            if (public != 401) return false
            localhost.read(request(body, token)) {
                it.isSuccessful && readLimited(it.body.source(), 64 * 1024)?.let { json ->
                    runCatching { JSONArray(json) }.isSuccess
                } == true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun rpc(token: String, action: String, value: String, timeout: Long): JSONObject? {
        val json = JSONObject().put("action", action).put(if (action == "add") "link" else "hash", value)
        val client = localhost.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(timeout, TimeUnit.MILLISECONDS).build()
        return try {
            client.read(request(json, token)) { response ->
                if (!response.isSuccessful) throw IOException("The torrent engine rejected the request")
                if (action == "rem") return@read null
                val body = readLimited(response.body.source(), 2 * 1024 * 1024)
                    ?: throw IOException("Torrent metadata response is too large")
                runCatching { JSONObject(body) }.getOrElse { throw IOException("Invalid torrent metadata response") }
            }
        } catch (_: java.io.InterruptedIOException) {
            throw IOException("Timed out waiting for the torrent engine")
        }
    }

    private fun request(json: JSONObject, token: String?) = Request.Builder().url("$torrentLoopback/torrents")
        .post(json.toString().toRequestBody(jsonType))
        .apply { if (token != null) header(torrentTokenHeader, token) }
        .build()

    private data class Prepared(val link: String, val selection: TorrentSelection, val file: File? = null)

    private suspend fun prepare(stream: StreamResult): Prepared {
        val address = stream.url
        if (address.startsWith("magnet:", ignoreCase = true)) {
            val selection = TorrentSelection.fromMagnet(address) ?: throw IOException("Invalid torrent magnet")
            return Prepared(address, selection)
        }
        val url = address.toHttpUrlOrNull()
        val metadata = if (url != null) {
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw IOException("Invalid torrent address")
            val request = Request.Builder().url(url).apply {
                validDownloadHeaders(stream).forEach { (key, value) -> header(key, value) }
            }.build()
            metadataHttp.read(request) {
                if (!it.isSuccessful) throw IOException("Couldn't read the torrent file")
                TorrentFileParser.readMetadata(it.body.byteStream())
            }
        } else withContext(Dispatchers.IO) {
            if (!stream.appLocalMedia) throw IOException("Unsupported torrent address")
            val uri = Uri.parse(address)
            val input = when (uri.scheme) {
                "content" -> app.contentResolver.openInputStream(uri)
                "file", null -> uri.path?.let { File(it).inputStream() }
                else -> null
            } ?: throw IOException("Couldn't open the torrent file")
            input.use(TorrentFileParser::readMetadata)
        }
        val selection = TorrentSelection.fromMagnet(TorrentFileParser.magnetFromMetadata(metadata))
            ?: throw IOException("Invalid torrent metadata")
        return withContext(Dispatchers.IO) {
            val file = File.createTempFile("torrent-", ".torrent", app.cacheDir)
            try {
                file.writeBytes(metadata)
                Prepared(Uri.fromFile(file).toString(), selection, file)
            } catch (failure: Exception) {
                file.delete()
                throw failure
            }
        }
    }

    private inner class EngineConnection : ServiceConnection {
        val ready = CompletableDeferred<String?>()
        var connected = false
            private set
        var token: String? = null

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            connected = true
            val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
                when (message.what) {
                    torrentStarted -> ready.complete(message.data.getString(torrentTokenKey))
                    torrentStartFailed -> ready.complete(null)
                }
                true
            })
            val request = Message.obtain(null, torrentStart).apply { replyTo = reply }
            runCatching { Messenger(service).send(request) }.onFailure { disconnected() }
        }

        override fun onServiceDisconnected(name: ComponentName) = disconnected()
        override fun onBindingDied(name: ComponentName) = disconnected()
        override fun onNullBinding(name: ComponentName) = disconnected()

        private fun disconnected() {
            connected = false
            token = null
            ready.complete(null)
        }
    }

    private companion object {
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val localhost = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .callTimeout(850, TimeUnit.MILLISECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
        val metadataHttp = AppNetwork.builder().callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()

        fun readLimited(body: okio.BufferedSource, limit: Int): String? {
            body.request(limit.toLong() + 1L)
            return if (body.buffer.size <= limit) body.readUtf8() else null
        }
    }
}
