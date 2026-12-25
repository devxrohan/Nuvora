package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun CacheStorageDialog(close: () -> Unit, openUpdates: () -> Unit) {
    val context = LocalContext.current
    val remote = usesTelevisionLayout()
    val cancelFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val scope = rememberCoroutineScope()
    val initial = remember(context) { AppCacheLimits.saved(context) }
    val active = remember(context) { AppCacheLimits.inUse(context) }
    val capacity = remember(context) { AppCacheLimits.capacity(context) }
    var image by rememberSaveable { mutableStateOf(initial.image.toString()) }
    var video by rememberSaveable { mutableStateOf(initial.video.toString()) }
    var other by rememberSaveable { mutableStateOf(initial.other.toString()) }
    var deleting by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<String?>(null) }
    val apkBytes by produceState(0L, context, revision) { value = AppUpdateInstaller.cachedUpdateBytes(context) }
    val chosen = AppCacheLimits(image.toIntOrNull() ?: 0, video.toIntOrNull() ?: 0, other.toIntOrNull() ?: 0)
    val valid = capacity.allows(chosen)
    val imageRange = capacity.imageRange
    val videoRange = capacity.videoRange
    val otherRange = capacity.otherRange
    AlertDialog(onDismissRequest = close, title = { Text(appTranslatedText("Cache limits")) }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = if (remote) 310.dp else 430.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(appTranslatedText("Limits apply after restarting Nuvora. Older cached files make room as new data is cached."),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${android.text.format.Formatter.formatShortFileSize(context, capacity.availableBytes)} free / ${android.text.format.Formatter.formatShortFileSize(context, capacity.totalBytes)}",
                style = MaterialTheme.typography.titleMedium)
            Text(appTranslatedFormat("Cache budget: %1\$s MiB", capacity.budgetMiB), style = MaterialTheme.typography.bodySmall)
            CacheLimitSlider("Image cache", "Posters, banners and provider artwork", image, { image = it }, imageRange, 32)
            HorizontalDivider()
            CacheLimitSlider("Video cache", "Temporary streaming data for both players", video, { video = it }, videoRange, 128)
            HorizontalDivider()
            CacheLimitSlider("Other cache", "Repository metadata, provider scripts and temporary subtitles", other, { other = it },
                otherRange, 16)
            if (!valid) Text(appTranslatedText("Reduce the cache limits to fit available storage."), color = MaterialTheme.colorScheme.error)
            HorizontalDivider()
            Text(appTranslatedText("App update"), style = MaterialTheme.typography.titleMedium)
            Text(if (apkBytes > 0) android.text.format.Formatter.formatShortFileSize(context, apkBytes) + " · " + appStringResource(R.string.catalog_downloaded)
                else appStringResource(R.string.ui_extra_no_downloaded_update), style = MaterialTheme.typography.bodyMedium)
            ActionFlow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DialogActionButton(onClick = openUpdates) { ActionLabel(appTranslatedText("Check for update")) }
                if (apkBytes > 0) DialogActionButton(enabled = !deleting, onClick = {
                    deleting = true
                    scope.launch {
                        try {
                            val removed = AppUpdateInstaller.deleteCachedUpdate(context)
                            info = if (removed) "Downloaded update removed." else "Finish or cancel the install before deleting the update."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            info = "Couldn't remove the downloaded update."
                        } finally {
                            deleting = false
                            revision++
                        }
                    }
                }) { ActionLabel(appTranslatedText("Delete APK")) }
            }
            if (active != initial) Text(appTranslatedText("Restart Nuvora to apply the saved limits."), style = MaterialTheme.typography.bodySmall)
            info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = {
        DialogActionButton(enabled = valid, onClick = {
            runCatching { AppCacheLimits.save(context, chosen.image, chosen.video, chosen.other) }
                .onSuccess { close() }.onFailure { info = it.message }
        }) { ActionLabel(appTranslatedText("Save limits")) }
    }, dismissButton = {
        val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        var initialFocusSet by remember { mutableStateOf(false) }
        LaunchedEffect(remote, windowFocused) {
            if (remote && windowFocused && !initialFocusSet) {
                withFrameNanos { }
                initialFocusSet = cancelFocus.requestFocus()
            }
        }
        DialogActionButton(onClick = close, modifier = Modifier.focusRequester(cancelFocus)) {
            ActionLabel(appTranslatedText("Cancel"))
        }
    })
}

@Composable
private fun CacheLimitSlider(label: String, description: String, value: String, change: (String) -> Unit,
                             range: IntRange, step: Int) {
    val number = value.toIntOrNull()
    val valid = number != null && number in range
    val sliderValue = (number ?: range.first).coerceIn(range).toFloat()
    val sliderRange = range.first.toFloat()..maxOf(range.first + 1, range.last).toFloat()
    val sliderEnabled = range.first < range.last
    fun setLimit(amount: Float) {
        val limit = if (amount >= range.last) range.last else
            range.first + ((amount - range.first) / step).roundToInt() * step
        change(limit.coerceIn(range).toString())
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AppTextField(value, { text -> change(text.filter(Char::isDigit).take(4)) },
                modifier = Modifier.width(96.dp),
                label = { Text("MiB") }, singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = !valid)
        }
        Slider(value = sliderValue, onValueChange = ::setLimit, valueRange = sliderRange,
            enabled = sliderEnabled,
            steps = 0,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(MaterialTheme.shapes.large)
                .remoteSliderKeys(usesTelevisionLayout() && sliderEnabled, sliderValue, sliderRange, step.toFloat(), ::setLimit))
        if (!valid) Text(appTranslatedFormat("Use %1\$s to %2\$s MiB.", range.first, range.last),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
