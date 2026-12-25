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

internal class UpdateNotifications(context: Context) {
    private val app = context.applicationContext
    private val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
    private val preferences = app.getSharedPreferences("update_notifications", Context.MODE_PRIVATE)

    fun permitPrompt(): Boolean {
        if (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED || preferences.getBoolean("permission_requested", false)) return false
        preferences.edit().putBoolean("permission_requested", true).apply()
        return true
    }

    fun appAvailable(release: GithubRelease): Boolean {
        val identifier = release.page.toString()
        if (preferences.getString("notified_release", null) == identifier) return true
        val body = release.notes.trim().take(3500).ifBlank { app.localizedAppResources().getString(R.string.update_open_notification) }
        return post("app", app.localizedAppResources().getString(R.string.update_available_title, release.tag),
            body, OPEN_APP_UPDATES).also { posted ->
            if (posted) preferences.edit().putString("notified_release", identifier).apply()
        }
    }

    fun extensionsUpdated(names: List<String>): Boolean =
        post("extensions", app.localizedAppResources().getString(R.string.update_extensions_title),
            names.distinct().joinToString(separator = "\n").take(3500), OPEN_EXTENSION_UPDATES)

    private fun post(tag: String, title: String, body: String, action: String): Boolean {
        if (!manager.areNotificationsEnabled() || Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        manager.createNotificationChannel(NotificationChannel(
            tag + "_updates", app.localizedAppResources().getString(if (tag == "app") R.string.ui_pref_category_app_updates else R.string.update_extensions_title),
            NotificationManager.IMPORTANCE_DEFAULT,
        ))
        val channel = tag + "_updates"
        if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = Intent(app, MainActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(app, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(body.lineSequence().firstOrNull())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true).setContentIntent(pending).build()
        return try {
            manager.notify(tag, 1, notification)
            true
        } catch (_: SecurityException) { false }
    }

    companion object {
        const val OPEN_APP_UPDATES = "com.devxrohan.nuvora.OPEN_APP_UPDATES"
        const val OPEN_EXTENSION_UPDATES = "com.devxrohan.nuvora.OPEN_EXTENSION_UPDATES"
    }
}
