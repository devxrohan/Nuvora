package com.devxrohan.nuvora

internal data class ProviderEpisodeNumber(val season: Int?, val episode: Int?)

private val seasonLabel = Regex("""(?i)\b(?:season|s)\s*[-.: ]*0*(\d{1,3})(?=\b|e\d)""")
private val episodeLabel = Regex("""(?i)(?:\b(?:episode|ep|e)|(?<=\d)e)\s*[-.: #]*0*(\d{1,5})\b""")
private val pairedLabel = Regex("""(?i)\b(\d{1,3})x(\d{1,5})\b""")
private val seasonRange = Regex("""(?i)\b(?:seasons?|s)\s*0*\d+\s*[-–]\s*s?0*\d+""")
private val releaseYear = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")
private val genericNameWords = setOf("episode", "ep", "e", "part", "chapter", "season")
private val seriesSuffix = Regex("""(?i)\b(?:all seasons|complete series|full series|tv series|web series|complete|all episodes|series)\b""")

private fun seasonIn(name: String): Int? {
    if (seasonRange.containsMatchIn(name)) return null
    return seasonLabel.findAll(name).map { it.groupValues[1].toInt() }.distinct().singleOrNull()
}

private fun providerWords(name: String): List<String> {
    val cleaned = seasonLabel.replace(seasonRange.replace(name, " "), " ")
    return metadataTitleWords(foldForSearch(seriesSuffix.replace(cleaned, " ")))
}

private fun List<String>.startsWithWords(prefix: List<String>) =
    prefix.isNotEmpty() && size >= prefix.size && subList(0, prefix.size) == prefix

private fun seasonListingMatches(expected: List<String>, name: String, season: Int): Boolean {
    if (seasonIn(name) != season) return false
    val marker = seasonLabel.find(name) ?: return false
    val beforeSeason = providerWords(name.substring(0, marker.range.first))
    // Providers can put a subtitle before the season and release metadata after it.
    return beforeSeason == expected || expected.size >= 2 && beforeSeason.startsWithWords(expected)
}

internal fun rejectedListing(title: TmdbTitle, result: ProviderTitle, episode: MediaEpisode?): String? {
    val season = if (episode != null) seasonIn(result.name) else null
    if (season != null && season != episode?.season) return "Different season"
    if (matchingProviderTitle(title, result)) return null
    val names = listOfNotNull(title.title, title.originalTitle).map(::providerWords)
    val provided = providerWords(result.name)
    val exact = provided.isNotEmpty() && provided in names
    val seasonMatch = episode != null && names.any { seasonListingMatches(it, result.name, episode.season) }
    val year = title.year.toIntOrNull()
    // Accept extra release text after a year marker only when the full title and year agree.
    val movieRelease = episode == null && year != null && releaseYear.findAll(result.name).any { marker ->
        marker.value.toInt() == year && providerWords(result.name.substring(0, marker.range.first)) in names
    }
    if (!exact && !seasonMatch && !movieRelease) return "Title mismatch"
    if (season == null && year != null && result.year != null && kotlin.math.abs(year - result.year) > 1) {
        return "Year mismatch"
    }
    val compatible = if (episode == null) {
        result.kind == MediaKind.movie || title.anilist && result.kind == MediaKind.anime
    } else result.kind != MediaKind.livestream
    return if (compatible) null else "Content type mismatch"
}

private fun episodeName(name: String): String? {
    val words = metadataTitleWords(foldForSearch(name))
    return words.joinToString(" ").takeIf {
        words.any { word -> word.any(Char::isLetter) && word !in genericNameWords }
    }
}

private data class EpisodeCandidate(
    val entry: MediaEpisode,
    val season: Int?,
    val number: Int,
    val explicitNumber: Boolean,
)

internal fun ProviderTitleDetail.episodeTokens(target: MediaEpisode): List<String> {
    val entries = item.episodes
    if (entries.isEmpty()) return emptyList()
    val displaySeasons = item.seasonNames.mapNotNull { row ->
        val id = row.number("season") ?: return@mapNotNull null
        val display = row.number("displaySeason") ?: row.text("name")?.let(::seasonIn) ?: return@mapNotNull null
        id to display
    }.toMap()
    val listingSeason = seasonIn(title.name) ?: seasonIn(item.title)
    val singleSeason = entries.all { it.season == entries.first().season }
    val candidates = entries.mapIndexed { index, entry ->
        val raw = episodeNumbers.getOrNull(index) ?: ProviderEpisodeNumber(entry.season, entry.episode)
        val pair = pairedLabel.find(entry.name)
        val namedSeason = pair?.groupValues?.get(1)?.toInt() ?: seasonIn(entry.name)
        val namedNumber = pair?.groupValues?.get(2)?.toInt()
            ?: episodeLabel.find(entry.name)?.groupValues?.get(1)?.toInt()
        val season = namedSeason ?: displaySeasons[entry.season] ?: when {
            singleSeason && listingSeason != null -> listingSeason
            raw.season == null || singleSeason && raw.season == 0 && target.season > 0 -> null
            else -> raw.season
        }
        val number = namedNumber ?: raw.episode?.takeIf { it > 0 } ?: entry.episode
        EpisodeCandidate(entry, season, number, namedNumber != null || (raw.episode ?: 0) > 0)
    }
    val targetName = episodeName(target.name)
    val date = target.airDate?.takeIf { it.isNotBlank() }
    val exact = candidates.filter { it.season == target.season && it.number == target.episode }
    if (exact.any { it.explicitNumber }) return exact.map { it.entry.url }.filter(String::isNotBlank).distinct()
    val identified = if (targetName == null && date == null) emptyList() else candidates.filter { candidate ->
        val entry = candidate.entry
        val sameName = targetName != null && episodeName(entry.name) == targetName
        val sameDay = date != null && (entry.airDate == date || entry.airedAt?.let {
            java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString() == date
        } == true)
        sameName || sameDay
    }
    if (identified.isNotEmpty() && identified.map { it.season to it.number }.distinct().size == 1) {
        return identified.map { it.entry.url }.filter(String::isNotBlank).distinct()
    }
    if (exact.isNotEmpty()) return exact.map { it.entry.url }.filter(String::isNotBlank).distinct()
    if (target.episode <= 0) return emptyList()

    // Each dub has its own episode list. Use position within the requested season,
    // or within a single unlabelled list when the provider does not expose seasons.
    val seasonEntries = candidates.filter { it.season == target.season }.ifEmpty {
        if (singleSeason && candidates.all { it.season == null }) candidates else emptyList()
    }
    return seasonEntries.groupBy { it.entry.dubStatus }.values.mapNotNull { group ->
        group.getOrNull(target.episode - 1)?.entry?.url
    }.filter(String::isNotBlank).distinct()
}
