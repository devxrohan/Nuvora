package com.devxrohan.nuvora

private const val ProviderEpisodeBatchSize = 20

internal fun providerEpisodeKey(episode: MediaEpisode): String =
    "${episode.season}:${episode.episode}:${episode.dubStatus.name}:${episode.url}"

internal class ProviderEpisodeCatalog(episodes: List<MediaEpisode>) {
    private val bySeason = episodes.distinctBy(::providerEpisodeKey).groupBy(MediaEpisode::season)
    val seasons: List<Int> = bySeason.keys.sorted()

    fun hasDubChoices(season: Int): Boolean {
        val statuses = bySeason[season].orEmpty().mapTo(hashSetOf(), MediaEpisode::dubStatus)
        return DubStatus.subbed in statuses && DubStatus.dubbed in statuses
    }

    fun pages(season: Int, dub: DubStatus): List<List<MediaEpisode>> {
        val entries = bySeason[season].orEmpty()
        val filtered = if (dub == DubStatus.none || !hasDubChoices(season)) entries
            else entries.filter { it.dubStatus == dub }
        return filtered.sortedBy(MediaEpisode::episode).chunked(ProviderEpisodeBatchSize)
    }
}

internal fun episodeRangeLabel(index: Int, episodes: List<MediaEpisode>): String {
    val first = episodes.first().episode
    val last = episodes.last().episode
    return if (first > 0 && last > first) "Episodes $first–$last" else if (first == last && first > 0)
        "Episode $first" else "Part ${index + 1}"
}
