package com.devxrohan.nuvora

internal data class SubtitleSearchTarget(
    val title: String,
    val imdbId: String?,
    val tmdbId: Int?,
    val season: Int?,
    val episode: Int?,
) {
    val hasId get() = imdbId != null || tmdbId != null

    fun withQuery(query: String): SubtitleSearchTarget {
        val text = query.trim()
        return if (text == title) this else copy(title = text, imdbId = null, tmdbId = null)
    }

    companion object {
        fun from(item: MediaItem, activeEpisode: MediaEpisode?): SubtitleSearchTarget {
            val imdbId = sequenceOf(item.imdbId, item.syncData["imdbId"], item.syncData["imdb_id"], item.syncData["imdb"])
                .mapNotNull(::subtitleImdbId).firstOrNull()
            val film = item.kind == MediaKind.movie && item.episodes.size <= 1
            val episodeSuffix = activeEpisode?.name?.let { " · $it" }
            val baseTitle = when {
                item.playbackParentUrl == null -> item.title
                episodeSuffix != null && item.title.endsWith(episodeSuffix) -> item.title.removeSuffix(episodeSuffix)
                else -> item.title.substringBeforeLast(" · ")
            }
            return SubtitleSearchTarget(
                title = baseTitle.trim(), imdbId = imdbId, tmdbId = item.tmdbId?.takeIf { it > 0 },
                season = if (film) null else (activeEpisode?.season ?: item.playbackSeason)?.takeIf { it > 0 },
                episode = if (film) null else (activeEpisode?.episode ?: item.playbackEpisode)?.takeIf { it > 0 },
            )
        }
    }
}

private val subtitleImdbPattern = Regex("""(?:tt)?([0-9]+)""", RegexOption.IGNORE_CASE)

private fun subtitleImdbId(raw: String?): String? =
    raw?.trim()?.let { subtitleImdbPattern.matchEntire(it) }?.groupValues?.get(1)?.let { "tt$it" }
