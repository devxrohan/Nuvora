package com.devxrohan.nuvora

import kotlin.math.roundToInt

internal enum class QualityPreference(val rank: Int, val label: String) {
    any(-1, "Any"), q360(1, "360p"), q480(2, "480p (SD)"),
    q720(3, "720p (HD)"), q1080(4, "1080p (FHD)"), q4k(6, "4K (UHD)"),
}
internal enum class QualityFilterMode(val label: String) {
    any("Sort only"), atOrAbove("At or above"), atOrBelow("At or below"),
}

private enum class QualityTier(val label: String) {
    Unknown("Auto"), Q360("360p"), Q480("480p"), Q720("720p"), Q1080("1080p"), Q1440("2K"), Q4K("4K")
}
private val filledLabel = Regex("^(\\d{3,4})\\s*p?$")
private val sizeNoise = Regex("\\d+(?:[.,]\\d+)?\\s*[KMGT]i?B\\b", RegexOption.IGNORE_CASE)
private val peerNoise = Regex(
    "(?:\uD83D\uDC64|\uD83D\uDC65|\uD83C\uDF31)\\s*\\d+|\\d+\\s*(?:seed(?:er)?s?|leech(?:er)?s?|peers?)\\b|" +
        "\\b(?:seed(?:er)?s?|leech(?:er)?s?|peers?)\\s*[:=]?\\s*\\d+|\\bS\\s*[:=]\\s*\\d+",
    RegexOption.IGNORE_CASE,
)
private val heights = listOf(
    Regex("\\b\\d{3,5}\\s*[x×]\\s*(\\d{3,5})\\b", RegexOption.IGNORE_CASE),
    Regex("\\b(\\d{3,4})\\s*[pi]\\b", RegexOption.IGNORE_CASE),
    Regex("\\b(2160|1440|1080|720|576|480|360|240)\\b"),
)
private val words = listOf(
    "\\b(?:4k|uhd|ultra[\\s-]?hd|4096)\\b" to QualityTier.Q4K,
    "\\b(?:2k|qhd)\\b" to QualityTier.Q1440,
    "\\b(?:fhd|full[\\s-]?hd)\\b" to QualityTier.Q1080,
    "\\blow[\\s-]?hd\\b" to QualityTier.Q480,
    "\\bhd\\b" to QualityTier.Q720,
    "\\bsd\\b" to QualityTier.Q480,
    "\\blow(?:est)?\\b" to QualityTier.Q360,
).map { (pattern, tier) -> Regex(pattern, RegexOption.IGNORE_CASE) to tier }

internal fun parseStreamQuality(value: Any?): Int? {
    val height = when (value) {
        is Number -> value.toDouble().takeIf(Double::isFinite)?.roundToInt()?.takeIf { it != 400 }
        is String -> when (val text = value.trim().lowercase()) {
            "auto" -> 0
            "4k", "uhd" -> 2160
            "2k" -> 1440
            else -> filledLabel.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()
        }
        else -> null
    }
    return height?.takeIf { it == 0 || it in 144..4320 }
}

private fun tierForHeight(height: Int) = when {
    height >= 1800 -> QualityTier.Q4K
    height >= 1260 -> QualityTier.Q1440
    height >= 900 -> QualityTier.Q1080
    height >= 600 -> QualityTier.Q720
    height >= 420 -> QualityTier.Q480
    else -> QualityTier.Q360
}

private fun detectTier(label: String): QualityTier {
    val clean = peerNoise.replace(sizeNoise.replace(label, " "), " ")
    val height = heights.firstNotNullOfOrNull { it.find(clean)?.groupValues?.get(1)?.toIntOrNull() }
    if (height != null) return tierForHeight(height)
    return words.firstOrNull { it.first.containsMatchIn(clean) }?.second ?: QualityTier.Unknown
}

private data class StreamQuality(val tier: QualityTier, val adaptive: Boolean)

private val streamQualityCache = android.util.LruCache<StreamResult, StreamQuality>(512)

private fun quality(stream: StreamResult): StreamQuality =
    streamQualityCache.get(stream) ?: resolveQuality(stream).also { streamQualityCache.put(stream, it) }

private fun resolveQuality(stream: StreamResult): StreamQuality {
    val height = stream.quality
    val declared = stream.linkDetails["quality"]?.let(::detectTier)?.takeUnless { it == QualityTier.Unknown }
    val tier = when {
        height != null && height > 0 -> tierForHeight(height)
        declared != null -> declared
        height == 0 -> QualityTier.Unknown
        else -> sequenceOf(stream.linkDetails["filename"], stream.linkDetails["title"], stream.source)
            .filterNotNull().map(::detectTier).firstOrNull { it != QualityTier.Unknown } ?: QualityTier.Unknown
    }
    return StreamQuality(tier, tier == QualityTier.Unknown && (height == 0 || stream.url.contains(".m3u8", true)))
}

internal fun qualityBadge(stream: StreamResult) = quality(stream).tier.label

internal fun StreamResult.matchesPreferredQuality(preference: QualityPreference): Boolean =
    preference == QualityPreference.any || quality(this).tier.ordinal == preference.rank

internal fun orderSources(
    streams: List<StreamResult>,
    preference: QualityPreference,
    mode: QualityFilterMode,
): List<StreamResult> {
    if (preference == QualityPreference.any || streams.size <= 1) return streams
    val rank = preference.rank
    val measured = streams.map { stream -> stream to quality(stream) }
    val eligible = measured.filter { (_, info) ->
        val tier = info.tier
        info.adaptive || tier == QualityTier.Unknown || when (mode) {
            QualityFilterMode.any -> true
            QualityFilterMode.atOrAbove -> tier.ordinal >= rank
            QualityFilterMode.atOrBelow -> tier.ordinal <= rank
        }
    }.ifEmpty { measured }
    return eligible.sortedWith(compareBy<Pair<StreamResult, StreamQuality>> {
        val info = it.second
        when {
            info.adaptive -> 0
            info.tier == QualityTier.Unknown -> 100
            info.tier.ordinal < rank -> rank - info.tier.ordinal
            info.tier.ordinal == rank -> 0
            else -> info.tier.ordinal
        }
    }.thenBy { it.second.adaptive }).map { it.first }
}
