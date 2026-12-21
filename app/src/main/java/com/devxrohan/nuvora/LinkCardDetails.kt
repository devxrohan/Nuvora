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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private val sourceUrl = Regex("""(?i)https?://[^\s]+""")
private val audioLabel = Regex("""(?i)\b(?:dual|multi)[ ._-]?audio\b""")
private val taggedAudio = Regex("""(?im)^(?:audio|languages?)\s*[:=]\s*([^\r\n]{1,120})""")
private val audioSeparators = Regex("""[,/+|;&]""")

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
        .distinctBy { it.lowercase().replace(Regex("""\s+"""), " ") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkCardDetails(
    stream: StreamResult, item: MediaItem, episode: MediaEpisode?, artwork: TmdbService,
) {
    val metadata = stream.linkDetails
    val label = remember(stream) { playerSourceLabel(stream) }
    val raw = remember(stream) {
        distinctLinkText(listOf(metadata["title"], metadata["description"], metadata["filename"], linkText(stream.formatHint), linkText(stream.source)))
    }
    val heading = metadata["filename"] ?: metadata["title"] ?: label.title
    val season = episode?.season ?: item.playbackSeason
    val number = episode?.episode ?: item.playbackEpisode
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
        val description = metadata["description"]?.takeUnless { it.equals(heading, true) }
            ?: raw.firstOrNull { it != heading && it.length > 20 && it != stream.source }
        description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        StreamFormatBadges(stream, artwork)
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
            ProviderBadge(stream.providerName, icon, artwork, Modifier.size(35.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showDetails) LinkCardDetails(stream, item, episode, artwork)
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

private fun advertisedLinkAudio(stream: StreamResult): String? =
    stream.linkDetails["audio"] ?: sequenceOf(
        stream.linkDetails["title"], stream.linkDetails["description"], stream.linkDetails["filename"],
        stream.formatHint, stream.source,
    ).mapNotNull { linkText(it) }.firstNotNullOfOrNull { text ->
        taggedAudio.find(text)?.groupValues?.get(1) ?: audioLabel.find(text)?.value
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
        val declared = advertisedLinkAudio(stream)?.split(audioSeparators).orEmpty().mapNotNull(::languageCodeOfTrack)
        val audioRank = when {
            audio in declared -> 0
            declared.isEmpty() -> 1
            else -> 2
        }
        stream to audioRank
    }.sortedWith(compareBy<Pair<StreamResult, Int>> {
        if (quality == QualityPreference.any || qualityBadge(it.first) == preferredQuality) 0 else 1
    }.thenBy { it.second }).map { it.first }
}

internal fun LazyListScope.rankedLinkCards(
    streams: List<StreamResult>,
    item: MediaItem,
    episode: MediaEpisode?,
    artwork: TmdbService,
    icon: (StreamResult) -> String?,
    play: (StreamResult) -> Unit,
) {
    itemsIndexed(streams, key = { _, stream ->
        listOf(stream.linkProviderKey(), stream.url, stream.headers.toSortedMap()).joinToString("\u0000")
    }) { index, stream ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (index == 0 || streams[index - 1].linkProviderKey() != stream.linkProviderKey()) {
                Text(stream.providerName, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinkResultCard(stream, item, episode, artwork, icon(stream), showDetails = true) { play(stream) }
        }
    }
}
