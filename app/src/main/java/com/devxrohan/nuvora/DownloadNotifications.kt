package com.devxrohan.nuvora

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal class DownloadNotifications(context: Context) {
    private val app = context.applicationContext
    private val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))

    fun queued(task: DownloadQueue.Task) {
        if (allowed()) send(task.job, queuedNotification(task))
    }

    fun queuedNotification(task: DownloadQueue.Task): Notification = notification(task)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentText(app.localizedAppResources().getString(R.string.ui_extra_waiting_download))
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, app.localizedAppResources().getString(R.string.ui_download_notification_paused_action), pauseAction(task)).build())
        .build()

    fun progress(task: DownloadQueue.Task, bytes: Long, size: Long) {
        if (!allowed()) return
        val percent = if (size > 0) (bytes.toDouble() / size * 100).toInt().coerceIn(0, 100) else 0
        send(task.job, notification(task)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentText(app.localizedAppResources().getString(R.string.ui_download_notification_running))
            .setProgress(100, percent, size <= 0)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, app.localizedAppResources().getString(R.string.ui_download_notification_paused_action), pauseAction(task)).build())
            .build())
    }

    fun complete(task: DownloadQueue.Task) {
        if (!allowed()) return
        send(task.job, notification(task)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentText(app.localizedAppResources().getString(R.string.ui_download_notification_completed))
            .setAutoCancel(true)
            .build())
    }

    fun season(id: Int, title: String, status: SeasonDownloadStatus) {
        if (!allowed()) return
        val resources = app.localizedAppResources()
        send(id, notification(id, title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentText(resources.getString(R.string.season_download_notification_progress, status.checked, status.total, status.queued))
            .setProgress(status.total, status.checked, status.checked == 0)
            .setOngoing(true)
            .build())
    }

    fun dismiss(id: Int) = manager.cancel(id)

    private fun allowed() = manager.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun notification(task: DownloadQueue.Task): Notification.Builder = notification(task.job, task.item.title)

    private fun notification(id: Int, title: String): Notification.Builder {
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, app.localizedAppResources().getString(R.string.nuvora_download_destination), NotificationManager.IMPORTANCE_LOW))
        }
        val intent = Intent(app, MainActivity::class.java).setAction(OPEN_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(app, id, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(app, CHANNEL).setContentTitle(title).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(pending)
    }

    private fun pauseAction(task: DownloadQueue.Task): PendingIntent {
        val intent = Intent(app, DownloadActionReceiver::class.java).setAction(PAUSE_DOWNLOAD)
            .setData(android.net.Uri.parse("nuvora://downloads/" + task.job + "/" + task.revision))
            .putExtra(DOWNLOAD_JOB, task.job)
            .putExtra(DOWNLOAD_REVISION, task.revision)
        return PendingIntent.getBroadcast(app, task.job, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun send(id: Int, notification: Notification) {
        try { manager.notify(id, notification) }
        catch (_: SecurityException) { }
    }

    companion object {
        const val OPEN_DOWNLOADS = "com.devxrohan.nuvora.OPEN_DOWNLOADS"
        private const val CHANNEL = "video_downloads"
    }
}
