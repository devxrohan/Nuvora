package com.devxrohan.nuvora

private fun testEpisode(token: String, number: Int) = MediaEpisode("Episode $number", token, 1, number,
    null, null, emptyMap(), null, null, null, null, DubStatus.none, null, emptyList())

fun main() {
    val movie = HistoryItem(MediaItem("Movie", "movie", "", kind = MediaKind.movie), 10_000, 90_000,
        resumeEpisodeToken = "expired-movie-token")
    check(providerHistoryToken("fresh-movie-token", emptyList(), null, movie) == "fresh-movie-token")
    val series = HistoryItem(MediaItem("Series", "series", "", kind = MediaKind.series), 10_000, 90_000,
        resumeEpisodeToken = "expired-episode-2", season = 1, episode = 2)
    val episodes = listOf(testEpisode("fresh-episode-1", 1), testEpisode("fresh-episode-2", 2), testEpisode("fresh-episode-3", 3))
    check(providerHistoryToken(null, episodes, testEpisode("expired-episode-2", 2), series) == "fresh-episode-2")
    check(providerHistoryToken(null, episodes, null, series) == "fresh-episode-2")
    check(providerHistoryToken(null, episodes, testEpisode("expired-episode-3", 3), series) == "fresh-episode-3")
    check(providerHistoryToken(null, emptyList(), testEpisode("episode-fallback", 2), series) == "episode-fallback")
    println("PASS: refreshed movie token, restored episode, and episode switching use the correct provider source token")
}
