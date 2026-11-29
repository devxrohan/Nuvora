package com.devxrohan.nuvora

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.Executors
import torrServer.TorrServer

internal const val torrentStart = 1
internal const val torrentStarted = 2
internal const val torrentStartFailed = 3
internal const val torrentTokenKey = "token"

// The bundled Go server can terminate its hosting process on a bind error.
class TorrentEngineService : Service() {
    private val startup = Executors.newSingleThreadExecutor()
    private var token: String? = null
    private val binder = Messenger(Handler(Looper.getMainLooper()) { request ->
        val reply = request.replyTo
        if (request.what != torrentStart || reply == null) return@Handler false
        startup.execute {
            val result = try {
                val current = token ?: startEngine().also { token = it }
                Message.obtain(null, torrentStarted).apply {
                    data = Bundle().apply { putString(torrentTokenKey, current) }
                }
            } catch (_: Exception) {
                Message.obtain(null, torrentStartFailed)
            } catch (_: LinkageError) {
                Message.obtain(null, torrentStartFailed)
            }
            runCatching { reply.send(result) }
        }
        true
    })

    private fun startEngine(): String {
        check(isTorrentWorker())
        val state = File(cacheDir, "torrent-engine")
        check(state.isDirectory || state.mkdirs())
        val secret = ByteArray(32).also(SecureRandom()::nextBytes).torrentHex()
        TorrServer.startTorrentServer(state.absolutePath, secret)
        return secret
    }

    override fun onBind(intent: Intent?): IBinder = binder.binder

    override fun onDestroy() {
        super.onDestroy()
        // This also stops the Go client and its peers without relying on the JNI stop routine.
        if (isTorrentWorker()) Process.killProcess(Process.myPid())
        startup.shutdownNow()
    }

    private fun isTorrentWorker(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching {
            File("/proc/self/cmdline").inputStream().use { stream ->
                val buffer = ByteArray(256)
                val size = stream.read(buffer)
                if (size <= 0) "" else buffer.decodeToString(endIndex = size).substringBefore('\u0000')
            }
        }.getOrDefault("")
        return name == packageName + ":torrent"
    }
}
