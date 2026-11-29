package com.devxrohan.nuvora

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal const val PAUSE_DOWNLOAD = "com.devxrohan.nuvora.PAUSE_DOWNLOAD"
internal const val DOWNLOAD_JOB = "job"
internal const val DOWNLOAD_REVISION = "revision"

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PAUSE_DOWNLOAD) return
        val job = intent.getIntExtra(DOWNLOAD_JOB, -1)
        val revision = intent.getIntExtra(DOWNLOAD_REVISION, -1)
        if (job <= 0 || revision < 0) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                DownloadQueue.get(app).pauseFromNotification(job, revision)
            } catch (_: java.io.IOException) {
                Log.w("Nuvora", "Couldn't pause the download from its notification")
            } finally {
                pending.finish()
            }
        }
    }
}

internal fun isCurrentDownloadPause(queued: Boolean, currentRevision: Int, actionRevision: Int): Boolean =
    queued && currentRevision == actionRevision
