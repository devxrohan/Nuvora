package com.devxrohan.nuvora

import java.security.MessageDigest

internal const val EPISODE_WATCHED_FRACTION = 0.90

internal data class EpisodeWatchState(val watched: Boolean, val fraction: Float, val durationMs: Long = 0L)

internal fun episodeWatchKey(
    parent: String,
    season: Int?,
    number: Int?,
    episodeUrl: String,
    dub: DubStatus,
): String {
    val identity = if (number != null && number > 0) "${season ?: 1}:$number" else episodeUrl
    return MessageDigest.getInstance("SHA-256").digest("$parent|$identity|${dub.name}".toByteArray())
        .joinToString("") { "%02x".format(it) }
}

internal class EpisodeCompletionCheck {
    private var lastDuration = 0L
    private var repeatedDuration = 0
    private var marked = false

    fun observe(position: Long, duration: Long): Boolean {
        if (marked || duration <= 0 || position < 0) return false
        if (duration != lastDuration) {
            lastDuration = duration
            repeatedDuration = 0
            return false
        }
        repeatedDuration = (repeatedDuration + 1).coerceAtMost(2)
        if (repeatedDuration < 2 || position.toDouble() / duration < EPISODE_WATCHED_FRACTION) return false
        marked = true
        return true
    }
}
