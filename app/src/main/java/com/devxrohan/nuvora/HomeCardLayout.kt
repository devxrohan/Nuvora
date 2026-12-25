package com.devxrohan.nuvora

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlin.math.roundToInt

private const val MaxHomeCardRadius = 20
private val CardSizeRange = 85..135

internal fun homeCardShape(radius: Int): Shape {
    val bounded = radius.coerceIn(0, MaxHomeCardRadius)
    return if (bounded == 0) RectangleShape else RoundedCornerShape(bounded.dp)
}

internal enum class HomeCardOrientation(val label: String) { Portrait("Portrait"), Landscape("Landscape") }

internal data class HomeCardPreferences(
    val orientation: HomeCardOrientation = HomeCardOrientation.Portrait,
    val radius: Int = 12,
    val overrides: Map<String, HomeCardOrientation> = emptyMap(),
    val globalSelected: Boolean = false,
    val sizePercent: Int = 100,
) {
    fun orientationFor(row: String, service: String, default: HomeCardOrientation = HomeCardOrientation.Portrait,
                       group: String? = null) =
        overrides[row] ?: group?.let { overrides[it] } ?: overrides["service:$service"] ?: if (globalSelected) orientation else default

    val sizeMultiplier: Float get() = sizePercent.coerceIn(CardSizeRange) / 100f

    fun json() = JSONObject().put("orientation", orientation.name).put("radius", radius).put("globalSelected", globalSelected)
        .put("sizePercent", sizePercent)
        .put("overrides", JSONObject(overrides.mapValues { it.value.name }))
}

internal fun readHomeCardPreferences(raw: String?): HomeCardPreferences {
    val data = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return HomeCardPreferences()
    fun orientation(value: String?) = HomeCardOrientation.entries.firstOrNull { it.name == value }
    val overrides = data.optJSONObject("overrides")
    return HomeCardPreferences(
        orientation(data.optString("orientation")) ?: HomeCardOrientation.Portrait,
        data.optInt("radius", 12).coerceIn(0, MaxHomeCardRadius),
        overrides?.keys()?.asSequence()?.mapNotNull { key ->
            orientation(overrides.optString(key))?.let { key to it }
        }?.toMap().orEmpty(),
        data.optBoolean("globalSelected"),
        data.optInt("sizePercent", 100).coerceIn(CardSizeRange),
    )
}

internal val LocalHomeCards = compositionLocalOf { HomeCardPreferences() }
internal val LocalHomeCardOrientation = compositionLocalOf<HomeCardOrientation?> { null }
internal val LocalShowCatalogQuality = compositionLocalOf { false }

@Composable
internal fun HomeCardRow(row: String, service: String, group: String? = null, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHomeCardOrientation provides LocalHomeCards.current.orientationFor(row, service, group = group), content = content)
}

@Composable
internal fun catalogPosterWidth(): androidx.compose.ui.unit.Dp {
    val television = usesTelevisionLayout()
    val base = if (LocalHomeCardOrientation.current == HomeCardOrientation.Landscape) {
        if (television) televisionBrowseMetrics().posterWidth * 1.52f else 196.dp
    } else if (television) televisionBrowseMetrics().posterWidth else 122.dp
    return base * LocalHomeCards.current.sizeMultiplier
}

private val releaseLabel = Regex("""(?i)\b(2160p?|4k|uhd|1080[pi]?|fhd|720[pi]?|hd|480p?|sd|hdcam|cam(?:rip)?|telesync|hdts|telecine|hdtc|dvdscr|screener|webdl|web[- .]dl|webrip|bluray|blu[- ]ray)\b""")

internal fun catalogQualityLabel(metadata: String?, title: String = ""): String? {
    val explicit = metadata?.trim()?.takeIf { it.isNotBlank() }
    val release = explicit?.let { releaseLabel.find(it)?.value }
        ?: title.takeIf { Regex("""(?i)(?:\b(?:2160p|1080p|720p|480p|hdcam|hdts|webrip)\b|[\[(]\s*(?:4k|hd|cam|fhd|uhd)\s*[\])])""").containsMatchIn(it) }
            ?.let { releaseLabel.findAll(it).lastOrNull()?.value }
    return when (release?.lowercase(java.util.Locale.ROOT)) {
        "2160", "2160p", "4k", "uhd" -> "4K"
        "1080", "1080p", "1080i", "fhd" -> "FHD"
        "720", "720p", "720i", "hd" -> "HD"
        "480", "480p", "sd" -> "SD"
        "hdcam", "cam", "camrip" -> "CAM"
        "telesync", "hdts" -> "TS"
        "telecine", "hdtc" -> "TC"
        "dvdscr", "screener" -> "SCR"
        "webdl", "web-dl", "web.dl", "web dl" -> "WEB-DL"
        "webrip" -> "WEBRip"
        "bluray", "blu-ray", "blu ray" -> "Blu-ray"
        else -> null
    }
}

@Composable
internal fun HomeCardLayoutDialog(
    preferences: HomeCardPreferences,
    targets: List<Pair<String, String>>,
    change: (HomeCardPreferences) -> Unit,
    close: () -> Unit,
) {
    var selected by remember { mutableStateOf<String?>(null) }
    var showOverrides by remember { mutableStateOf(false) }
    val byName = remember(targets) { targets.distinctBy { it.first } }
    val remote = usesTelevisionLayout()
    val shapeFocus = remember { FocusRequester() }
    val range = 0f..MaxHomeCardRadius.toFloat()
    val updateRadius: (Float) -> Unit = { change(preferences.copy(radius = it.roundToInt().coerceIn(0, MaxHomeCardRadius))) }
    val sizes = CardSizeRange.first.toFloat()..CardSizeRange.last.toFloat()
    val updateSize: (Float) -> Unit = { change(preferences.copy(sizePercent = it.roundToInt().coerceIn(CardSizeRange))) }
    AlertDialog(onDismissRequest = close, title = { Text(appTranslatedText("Home card layout")) }, text = {
        val focusedWindow = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(remote, focusedWindow) {
            if (remote && focusedWindow) {
                withFrameNanos { }
                runCatching { shapeFocus.requestFocus() }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = if (remote) 440.dp else 360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(appTranslatedText("Default card shape"), style = MaterialTheme.typography.titleMedium)
                ActionFlow {
                    HomeCardOrientation.entries.forEach { orientation ->
                        CatalogChoiceChip(preferences.orientation == orientation, {
                            change(preferences.copy(orientation = orientation, globalSelected = true))
                        }, label = { ActionLabel(appTranslatedText(orientation.label)) },
                            modifier = if (orientation == HomeCardOrientation.Portrait) Modifier.focusRequester(shapeFocus) else Modifier)
                    }
                }
                val landscape = preferences.orientation == HomeCardOrientation.Landscape
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(if (landscape) 124.dp else 68.dp)
                        .aspectRatio(if (landscape) BackdropAspectRatio else PosterAspectRatio)
                        .background(MaterialTheme.colorScheme.primaryContainer, homeCardShape(preferences.radius)))
                }
                Text(appStringResource(R.string.home_card_size_label, preferences.sizePercent), style = MaterialTheme.typography.labelLarge)
                Text(appTranslatedText("Applies to Home rows and Watchlist."), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(value = preferences.sizePercent.toFloat(), onValueChange = updateSize, valueRange = sizes,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight().remoteSliderKeys(remote, preferences.sizePercent.toFloat(), sizes, 5f, updateSize))
                Text(appTranslatedFormat("Corner radius · %1\$s dp", preferences.radius), style = MaterialTheme.typography.labelLarge)
                Slider(value = preferences.radius.toFloat(), onValueChange = updateRadius, valueRange = range,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight()
                        .remoteSliderKeys(remote, preferences.radius.toFloat(), range, 1f, updateRadius))
                HorizontalDivider()
            }
            if (byName.isNotEmpty()) item {
                SettingsTile(appTranslatedText("Exceptions"), appTranslatedText(if (showOverrides) "Hide row choices" else "Choose a different shape for a row")) {
                    showOverrides = !showOverrides
                }
            }
            if (showOverrides) items(byName, key = { it.first }) { (key, label) ->
                SettingsTile(label, appTranslatedText(preferences.overrides[key]?.label ?: "Use default")) { selected = key }
            }
        }
    }, confirmButton = { DialogActionButton(onClick = close) { ActionLabel(appTranslatedText("Done")) } })
    selected?.let { target ->
        val options = HomeCardOrientation.entries.map { it.name to appTranslatedText(it.label) }
        val title = byName.firstOrNull { it.first == target }?.second ?: appTranslatedText("All rows")
        ChoiceDialog(title, listOf("default" to appTranslatedText("Use default")) + options,
            preferences.overrides[target]?.name ?: "default",
            close = { selected = null },
        ) { value ->
            val orientation = HomeCardOrientation.entries.firstOrNull { it.name == value }
            change(preferences.copy(overrides = if (orientation == null) preferences.overrides - target
                else preferences.overrides + (target to orientation)))
        }
    }
}
