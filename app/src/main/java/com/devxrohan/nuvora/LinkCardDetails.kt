package com.devxrohan.nuvora

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull

import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private val sourceUrl = Regex("""(?i)https?://[^\s]+""")
private val audioLabel = Regex("""(?i)\b(?:dual|multi)[ ._-]?audio\b""")
private val taggedAudio = Regex("""(?im)^(?:audio|languages?)\s*[:=]\s*([^\r\n]{1,120})""")
private val audioSeparators = Regex("""[,/+|;&]""")
private val repeatedWhitespace = Regex("""\s+""")
private val rowKeys = android.util.LruCache<Triple<String, String, Map<String, String>>, String>(512)

private fun linkRowKey(stream: StreamResult): String {
    val key = stream.sourceChoiceKey()
    return rowKeys.get(key) ?: listOf(key.first, key.second, key.third.toSortedMap())
        .joinToString("\u0000").also { rowKeys.put(key, it) }
}

internal class LinkProviderIcons {
    private val addresses = mutableMapOf<String, String?>()
    private val images = android.util.LruCache<String, android.graphics.Bitmap>(40)
    private val failed = android.util.LruCache<String, Long>(40)
    private val requests = RequestCoalescer<String, android.graphics.Bitmap?>()

    fun address(provider: String, find: () -> String?): String? {
        if (!addresses.containsKey(provider)) addresses[provider] = find()
        return addresses[provider]
    }

    fun cached(url: String): android.graphics.Bitmap? = images.get(url)

    suspend fun load(url: String, artwork: TmdbService): android.graphics.Bitmap? = requests.await(url) {
        cached(url) ?: if ((failed.get(url) ?: 0L) > android.os.SystemClock.elapsedRealtime()) null else {
            val bitmap = artwork.artwork(url, wide = false, providerIcon = true, compactIcon = true)
            if (bitmap != null) images.put(url, bitmap)
            else failed.put(url, android.os.SystemClock.elapsedRealtime() + 30_000L)
            bitmap
        }
    }
}

private fun linkText(value: Any?): String? = when (value) {
    is String -> value
    is Number -> value.toString()
    is JSONArray -> (0 until value.length()).mapNotNull { index ->
        when (val item = value.opt(index)) {
            is String -> item
            is Number -> item.toString()
            else -> null
        }
    }.joinToString(", ")
    else -> null
}?.replace(sourceUrl, "")?.trim()?.take(600)?.takeIf(String::isNotBlank)

internal fun sourceLinkDetails(row: JSONObject, provider: String? = null): Map<String, String> {
    val hints = row.optJSONObject("behaviorHints")
    fun field(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
        linkText(row.opt(name)) ?: linkText(hints?.opt(name))
    }
    return buildMap {
        field("title", "name")?.let { put("title", it) }
        field("description", "streamSubtitle")?.let { put("description", it) }
        field("size", "fileSize")?.let { put("size", it) }
        hints?.optLong("videoSize")?.takeIf { it > 0 }?.let { put("size", formatFileSize(it, 1)) }
        field("filename", "fileName")?.let { put("filename", it) }
        field("source", "server", "host")?.let { put("source", it) }
        field("audio", "audioLanguage", "audioLanguages", "languages", "language", "lang")?.let { put("audio", it) }
        field("audioCodec")?.let { put("audioCodec", it) }
        field("videoCodec", "codec")?.let { put("videoCodec", it) }
        field("quality", "resolution")?.let { put("quality", it) }
        field("seeders", "seeds")?.let { put("seeders", it) }
        field("bitrate")?.let { put("bitrate", it) }
        provider?.let { put("addon", it) }
    }
}

private fun distinctLinkText(values: List<String?>): List<String> =
    values.mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
        .distinctBy { it.lowercase().replace(repeatedWhitespace, " ") }

private data class LinkCardKey(val stream: StreamResult, val season: Int?, val episode: Int?)
private data class LinkCardText(val heading: String, val provider: String, val facts: List<String>, val description: String?)
private val linkCardTextCache = android.util.LruCache<LinkCardKey, LinkCardText>(384)

private fun linkCardText(stream: StreamResult, season: Int?, number: Int?): LinkCardText {
    val metadata = stream.linkDetails
    val label = playerSourceLabel(stream)
    val raw = distinctLinkText(listOf(metadata["title"], metadata["description"], metadata["filename"],
        linkText(stream.formatHint), linkText(stream.source)))
    val heading = metadata["filename"] ?: metadata["title"] ?: label.title
    val episodeLabel = number?.takeIf { it > 0 }?.let {
        if (season != null && season > 0) "S${season.toString().padStart(2, '0')} E${it.toString().padStart(2, '0')}"
        else "Episode $it"
    }
    val audio = advertisedLinkAudio(stream)
    val resolution = stream.quality?.takeIf { it > 0 }?.let { "${it}p" }
        ?: metadata["quality"]?.takeUnless { it.equals("Auto", true) } ?: label.quality
    val provider = distinctLinkText(listOf(metadata["addon"], stream.providerName, metadata["source"]))
        .joinToString(" · ")
    val size = metadata["size"] ?: label.size
    val facts = distinctLinkText(listOf(episodeLabel, resolution, size,
        audio?.let { "Audio: $it" }, metadata["audioCodec"], metadata["videoCodec"],
        metadata["seeders"]?.let { "Seeders: $it" }, metadata["bitrate"]?.let { "Bitrate: $it" }))
    val description = metadata["description"]?.takeUnless { it.equals(heading, true) }
        ?: raw.firstOrNull { it != heading && it.length > 20 && it != stream.source }
    return LinkCardText(heading, provider, facts, description)
}

private fun cachedLinkCardText(stream: StreamResult, season: Int?, number: Int?): LinkCardText {
    val key = LinkCardKey(stream, season, number)
    return linkCardTextCache.get(key) ?: linkCardText(stream, season, number).also { linkCardTextCache.put(key, it) }
}

internal fun prepareLinkCardRows(streams: List<StreamResult>, item: MediaItem, episode: MediaEpisode?) {
    val season = episode?.season ?: item.playbackSeason
    val number = episode?.episode ?: item.playbackEpisode
    streams.forEach { stream ->
        linkRowKey(stream)
        cachedLinkCardText(stream, season, number)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkCardDetails(
    stream: StreamResult, item: MediaItem, episode: MediaEpisode?, artwork: TmdbService,
    compactBadges: Boolean = false,
) {
    val season = episode?.season ?: item.playbackSeason
    val number = episode?.episode ?: item.playbackEpisode
    val text = remember(stream, season, number) { cachedLinkCardText(stream, season, number) }
    val (heading, provider, facts, description) = text
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(heading, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (provider.isNotBlank() && !provider.equals(heading, true)) {
            Text(provider, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (facts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (fact in facts) Text(fact, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        StreamFormatBadges(stream, artwork, compact = compactBadges)
    }
}

@Composable
internal fun LinkResultCard(
    stream: StreamResult,
    item: MediaItem,
    episode: MediaEpisode?,
    artwork: TmdbService,
    icon: String?,
    showDetails: Boolean = stream.addonOrigin != null,
    compactBadges: Boolean = false,
    icons: LinkProviderIcons? = null,
    play: () -> Unit,
) {
    Surface(
        onClick = play,
        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).tvFocusHighlight(MaterialTheme.shapes.medium),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f)),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProviderBadge(stream.providerName, icon, artwork, Modifier.size(35.dp),
                fallbackIcon = R.drawable.ic_player_sources, linkIcons = icons)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showDetails) LinkCardDetails(stream, item, episode, artwork, compactBadges)
                else {
                    val label = playerSourceLabel(stream)
                    Text(label.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    StreamFormatBadges(stream, artwork, size = label.size)
                }
            }
        }
    }
}

internal fun StreamResult.linkProviderKey(): String = addonOrigin ?: providerName

private data class LinkAudio(val label: String?, val stated: List<String>)
private val linkAudioCache = android.util.LruCache<StreamResult, LinkAudio>(512)
private val languageMarkers = android.util.LruCache<String, Regex>(48)

private fun linkAudio(stream: StreamResult): LinkAudio =
    linkAudioCache.get(stream) ?: extractLinkAudio(stream).also { linkAudioCache.put(stream, it) }

private fun advertisedLinkAudio(stream: StreamResult): String? = linkAudio(stream).label

private fun extractLinkAudio(stream: StreamResult): LinkAudio {
    val label = stream.linkDetails["audio"] ?: sequenceOf(
        stream.linkDetails["title"], stream.linkDetails["description"], stream.linkDetails["filename"],
        stream.formatHint, stream.source,
    ).mapNotNull { linkText(it) }.firstNotNullOfOrNull { text ->
        taggedAudio.find(text)?.groupValues?.get(1) ?: audioLabel.find(text)?.value
    }
    return LinkAudio(label, label?.split(audioSeparators).orEmpty().mapNotNull(::languageCodeOfTrack))
}

internal fun StreamResult.hasPreferredDiscoveryAudio(language: String): Boolean {
    val preferred = languageCodeOf(language) ?: return false
    val extra = sequenceOf(linkDetails["audioLanguage"], linkDetails["language"])
        .filterNotNull().flatMap { it.split(audioSeparators).asSequence() }.mapNotNull(::languageCodeOfTrack)
    return preferred in linkAudio(this).stated || preferred in extra || languageMentionedInRelease(preferred)
}

private fun StreamResult.languageMentionedInRelease(language: String): Boolean {
    val name = trackLanguageName(language) ?: return false
    val marker = languageMarkers.get(name)
        ?: Regex("""(?i)(?<![\p{L}\p{N}])""" + Regex.escape(name) + """(?![\p{L}\p{N}])""")
            .also { languageMarkers.put(name, it) }
    return sequenceOf(source, formatHint, linkDetails["title"], linkDetails["filename"])
        .filterNotNull().any(marker::containsMatchIn)
}

internal fun orderDiscoverySources(
    streams: List<StreamResult>,
    quality: QualityPreference,
    filter: QualityFilterMode,
    audioLanguage: String,
    audioFirst: Boolean = false,
): List<StreamResult> {
    val preferred = orderLinkPageSources(streams, quality, filter, audioLanguage)
    val all = (preferred + streams).distinctBy(StreamResult::sourceChoiceKey)
    if (!audioFirst) return all
    val (preferredAudio, otherAudio) = all.partition { it.hasPreferredDiscoveryAudio(audioLanguage) }
    return preferredAudio + otherAudio
}

internal fun orderLinkPageSources(
    streams: List<StreamResult>,
    quality: QualityPreference,
    filter: QualityFilterMode,
    audioLanguage: String,
): List<StreamResult> {
    val ranked = orderSources(streams.distinctBy(StreamResult::sourceChoiceKey), quality, filter)
    val audio = languageCodeOf(audioLanguage) ?: return ranked
    val preferredQuality = quality.label.substringBefore(" (")
    return ranked.map { stream ->
        val declared = linkAudio(stream).stated
        val audioRank = when {
            audio in declared -> 0
            declared.isEmpty() -> 1
            else -> 2
        }
        val qualityRank = if (quality == QualityPreference.any || qualityBadge(stream) == preferredQuality) 0 else 1
        Triple(stream, qualityRank, audioRank)
    }.sortedWith(compareBy<Triple<StreamResult, Int, Int>> { it.second }.thenBy { it.third }).map { it.first }
}

internal data class LinkQualitySection(val key: String, val quality: String, val streams: List<StreamResult>)

internal fun groupDiscoveryLinks(
    streams: List<StreamResult>,
    audioLanguage: String? = null,
): List<LinkQualitySection> {
    return streams.groupBy(::qualityBadge).map { (quality, group) ->
        val rows = if (audioLanguage == null) group else {
            val (preferred, other) = group.partition { it.hasPreferredDiscoveryAudio(audioLanguage) }
            preferred + other
        }
        LinkQualitySection(quality, quality, rows)
    }
}

@Composable
internal fun <Input : Any, Output> rememberLinkPresentation(
    identity: Any,
    input: Input,
    initial: Output,
    deferWhileScrolling: LazyListState? = null,
    readInput: (() -> Input)? = null,
    navigationPaused: () -> Boolean = { false },
    onPresentation: (Output) -> Unit = {},
    stageInput: ((Input?, Input) -> Input)? = null,
    transform: (Input) -> Output,
): State<Output> {
    val latestInput = rememberUpdatedState(input)
    val latestReader = rememberUpdatedState(readInput)
    val latestNavigation = rememberUpdatedState(navigationPaused)
    fun currentInput() = latestReader.value?.invoke() ?: latestInput.value
    fun scrolling() = deferWhileScrolling?.isScrollInProgress == true || latestNavigation.value()
    val latestTransform = rememberUpdatedState(transform)
    val latestOnPresentation = rememberUpdatedState(onPresentation)
    val latestStage = rememberUpdatedState(stageInput)
    val result = remember(identity) { mutableStateOf(initial) }
    LaunchedEffect(identity, deferWhileScrolling) {
        var delivered: Input? = null
        snapshotFlow {
            if (scrolling()) null else currentInput()
        }.filterNotNull().conflate().collect {
            while (!scrolling()) {
                val target = currentInput()
                val build = latestTransform.value
                val stage = latestStage.value
                val previous = delivered
                val (admitted, presentation) = withContext(Dispatchers.Default) {
                    val admitted = stage?.invoke(previous, target) ?: target
                    admitted to if (admitted == previous) null else build(admitted)
                }
                if (scrolling()) break
                if (presentation != null) {
                    result.value = presentation
                    latestOnPresentation.value(presentation)
                    delivered = admitted
                }
                if (admitted == target || stage == null) break
                delay(160)
            }
        }
    }
    return result
}

@Composable
internal fun linkListEntrance(visible: Boolean): Modifier {
    val opacity = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible && opacity.value < 1f) opacity.animateTo(1f, tween(145))
    }
    return Modifier.graphicsLayer { this.alpha = opacity.value }
}

@Composable
internal fun SourceEmptyMessage(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        textAlign = TextAlign.Center, color = color, style = MaterialTheme.typography.bodyMedium)
}

internal fun LazyListScope.rankedLinkCards(
    sections: List<LinkQualitySection>,
    item: MediaItem,
    episode: MediaEpisode?,
    artwork: TmdbService,
    icon: (StreamResult) -> String?,
    icons: LinkProviderIcons? = null,
    play: (StreamResult) -> Unit,
) {
    for (section in sections) {
        item(key = "quality-" + section.key, contentType = "quality-header") {
            Text(section.quality, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(section.streams, key = { linkRowKey(it) }, contentType = { "link-card" }) { stream ->
            LinkResultCard(stream, item, episode, artwork,
                icons?.address(stream.linkProviderKey()) { icon(stream) } ?: if (icons == null) icon(stream) else null,
                showDetails = true, compactBadges = true, icons = icons) {
                play(stream)
            }
        }
    }
}
