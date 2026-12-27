package com.devxrohan.nuvora

import java.time.LocalDate

internal enum class ReleaseAlertType(val label: String) {
    Episode("New episode"), Season("New season"), Sequel("Next movie"),
}

internal fun releaseDateQualifies(date: LocalDate?, followedOn: LocalDate, today: LocalDate): Boolean =
    date != null && date.isAfter(followedOn) && !date.isAfter(today)

private val numberedRelease = Regex("""S(\d+)(?:E(\d+))?""")

private fun releaseNumber(key: String): Long? {
    val parts = numberedRelease.matchEntire(key)?.groupValues ?: return null
    val season = parts[1].toIntOrNull() ?: return null
    val episode = parts[2].toIntOrNull() ?: 0
    return (season.toLong() shl 32) + episode
}

internal fun isNewReleaseEvent(type: ReleaseAlertType, key: String, previous: String?): Boolean {
    if (key == previous) return false
    if (previous == null || type == ReleaseAlertType.Sequel) return true
    val candidate = releaseNumber(key) ?: return true
    val delivered = releaseNumber(previous) ?: return true
    return candidate > delivered
}
