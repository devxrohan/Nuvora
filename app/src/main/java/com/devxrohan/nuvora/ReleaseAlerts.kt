package com.devxrohan.nuvora

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

internal enum class ReleaseAlertType(val label: String) {
    Episode("New episode"), Season("New season"), Sequel("Next movie"),
}

internal data class FollowedRelease(val key: String, val item: MediaItem, val type: ReleaseAlertType,
                                    val since: LocalDate, val delivered: String?, val revision: Long)

internal data class ReleaseEvent(val key: String, val title: String, val description: String,
                                 val poster: String?, val destination: TmdbTitle)

internal class ReleaseAlerts(context: Context) {
    private val app = context.applicationContext
    private val settings = app.getSharedPreferences("release_alerts", Context.MODE_PRIVATE)
    private val scheduler = app.getSystemService(JobScheduler::class.java)

    fun subscriptions(): List<FollowedRelease> = settings.all.mapNotNull { (key, raw) ->
        runCatching {
            val row = JSONObject(raw as String)
            FollowedRelease(key, MediaItem.from(row.getJSONObject("item")), ReleaseAlertType.valueOf(row.getString("type")),
                LocalDate.parse(row.getString("since")), row.text("delivered"), row.optLong("revision"))
        }.getOrNull()
    }

    private fun key(item: MediaItem, type: ReleaseAlertType) = "${item.parentPlaybackUrl}:${type.name}"
    fun selected(item: MediaItem): Set<ReleaseAlertType> =
        ReleaseAlertType.entries.filter { settings.contains(key(item, it)) }.toSet()

    fun save(item: MediaItem, types: Set<ReleaseAlertType>): Boolean {
        val simplified = MediaItem(title = item.title, url = item.parentPlaybackUrl, posterUrl = item.posterUrl,
            kind = item.kind, year = item.year, imdbId = item.imdbId, tmdbId = item.tmdbId, source = item.source)
        val transaction = settings.edit()
        ReleaseAlertType.entries.forEach { type ->
            val key = key(item, type)
            if (type !in types) transaction.remove(key)
            else if (!settings.contains(key)) transaction.putString(key, JSONObject()
                .put("item", simplified.json()).put("type", type.name).put("since", LocalDate.now().toString())
                .put("revision", System.currentTimeMillis()).toString())
        }
        if (!transaction.commit()) return false
        return schedule()
    }

    fun schedule(): Boolean {
        val jobs = scheduler ?: return false
        if (settings.all.isEmpty()) {
            jobs.cancel(JobId)
            return true
        }
        if (jobs.getPendingJob(JobId) != null) return true
        val job = JobInfo.Builder(JobId, ComponentName(app, ReleaseAlertJob::class.java))
            .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(TimeUnit.HOURS.toMillis(6), TimeUnit.HOURS.toMillis(1)).build()
        return jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    fun canNotify(): Boolean {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    suspend fun deliver(follow: FollowedRelease, event: ReleaseEvent, catalog: TmdbService) {
        if (!canNotify() || event.key == follow.delivered) return
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(Channel, app.localizedAppResources().getString(R.string.ui_label_7d3eb1c9d52e), NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(Channel)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val picture = event.poster?.let { path -> tmdbLookup {
            catalog.artwork(path, false, target = ArtworkTarget(340, 510, true))
        } }
        val current = settings.getString(follow.key, null)?.let { JSONObject(it) } ?: return
        if (current.optLong("revision") != follow.revision || current.text("delivered") == event.key) return
        val destination = event.destination
        val open = Intent(app, MainActivity::class.java).setAction(OpenAction)
            .setData(android.net.Uri.Builder().scheme("nuvora").authority("release")
                .appendPath(destination.kind).appendPath(destination.id.toString()).build())
            .putExtra("title", destination.title).putExtra("poster", destination.poster)
            .putExtra("overview", destination.overview.take(1000))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(app, Channel).setSmallIcon(R.drawable.ic_release_bell)
            .setContentTitle(event.title).setContentText(event.description).setContentIntent(pending).setAutoCancel(true)
        if (picture != null) notification.setLargeIcon(picture)
            .setStyle(Notification.BigPictureStyle().bigPicture(picture).setSummaryText(event.description))
        else notification.setStyle(Notification.BigTextStyle().bigText(event.description))
        try {
            manager.notify(follow.key, 1, notification.build())
            settings.edit().putString(follow.key, current.put("delivered", event.key).toString()).commit()
        } catch (_: SecurityException) { }
    }

    companion object {
        const val OpenAction = "com.devxrohan.nuvora.OPEN_RELEASE_ALERT"
        private const val JobId = 740280
        private const val Channel = "followed_releases"
    }
}

internal fun releaseNotificationTitle(intent: Intent): TmdbTitle? {
    val path = intent.data?.takeIf { it.scheme == "nuvora" && it.host == "release" }?.pathSegments ?: return null
    val kind = path.getOrNull(0)?.takeIf { it in setOf("movie", "tv") } ?: return null
    val id = path.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val title = intent.getStringExtra("title")?.takeIf(String::isNotBlank) ?: return null
    return TmdbTitle(id, kind, title, intent.getStringExtra("poster"), null, "", intent.getStringExtra("overview").orEmpty())
}

class ReleaseAlertJob : JobService() {
    private var job: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        job = CoroutineScope(Dispatchers.IO).launch {
            var retry = false
            try {
                val follows = ReleaseAlerts(this@ReleaseAlertJob)
                if (!follows.canNotify()) return@launch
                val settings = SettingsRepository(this@ReleaseAlertJob).settings.value
                if (!hasTmdbCatalog(settings.tmdbKey)) return@launch
                val catalog = TmdbService(applicationContext, AddonRepository(applicationContext))
                val groups = follows.subscriptions().groupBy { it.item.parentPlaybackUrl }
                for (group in groups.values) {
                    val result = withTimeoutOrNull(20_000) {
                        for (entry in group) {
                            val event = catalog.followedRelease(entry, settings.tmdbKey)
                            if (event != null) follows.deliver(entry, event, catalog)
                        }
                        true
                    }
                    if (result != true) retry = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                retry = true
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext()[Job]?.isActive == true) jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        job = null
        return true
    }
}

@Composable
internal fun ReleaseAlertButton(item: MediaItem) {
    if (item.kind !in setOf(MediaKind.movie, MediaKind.series, MediaKind.anime)) return
    val context = LocalContext.current
    val alerts = remember(context.applicationContext) { ReleaseAlerts(context) }
    var shown by remember(item.parentPlaybackUrl) { mutableStateOf(false) }
    var saved by remember(item.parentPlaybackUrl) { mutableStateOf(alerts.selected(item)) }
    var selected by remember(item.parentPlaybackUrl) { mutableStateOf(saved) }
    var error by remember(item.parentPlaybackUrl) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    IconButton(onClick = { selected = saved; shown = true }, modifier = Modifier.tvIconFocus()) {
        Icon(painterResource(if (saved.isNotEmpty()) R.drawable.ic_release_bell_filled else R.drawable.ic_release_bell),
            if (saved.isNotEmpty()) "Release alerts on" else "Release alerts",
            tint = if (saved.isNotEmpty()) androidx.compose.ui.graphics.Color.White else LocalContentColor.current)
    }
    if (!shown) return
    AlertDialog(onDismissRequest = { shown = false }, title = { Text(appTranslatedText("Release alerts")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                val options = if (item.kind == MediaKind.movie) listOf(ReleaseAlertType.Sequel)
                    else listOf(ReleaseAlertType.Episode, ReleaseAlertType.Season)
                for (type in options) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(type in selected, { enabled -> selected = if (enabled) selected + type else selected - type })
                    Text(type.label)
                }
                if (error) Text(appTranslatedText("Could not schedule checks. Try again."), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { DialogActionButton(onClick = {
            error = !alerts.save(item, selected)
            if (error) return@DialogActionButton
            saved = selected
            shown = false
            if (saved.isNotEmpty() && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }) { ActionLabel(appTranslatedText("Save")) } },
        dismissButton = { DialogActionButton(onClick = { shown = false }) { ActionLabel(appTranslatedText("Cancel")) } })
}
