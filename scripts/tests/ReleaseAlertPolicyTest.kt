package com.devxrohan.nuvora

import java.time.LocalDate

internal fun main() {
    val subscribed = LocalDate.of(2026, 12, 20)
    val today = LocalDate.of(2026, 12, 27)
    check(!releaseDateQualifies(null, subscribed, today))
    check(!releaseDateQualifies(subscribed.minusDays(1), subscribed, today))
    check(!releaseDateQualifies(subscribed, subscribed, today))
    check(releaseDateQualifies(subscribed.plusDays(1), subscribed, today))
    check(releaseDateQualifies(today, subscribed, today))
    check(!releaseDateQualifies(today.plusDays(1), subscribed, today))

    check(isNewReleaseEvent(ReleaseAlertType.Episode, "S1E1", null))
    check(isNewReleaseEvent(ReleaseAlertType.Episode, "S1E10", "S1E9"))
    check(isNewReleaseEvent(ReleaseAlertType.Episode, "S2E1", "S1E10"))
    check(!isNewReleaseEvent(ReleaseAlertType.Episode, "S2E1", "S2E1"))
    check(!isNewReleaseEvent(ReleaseAlertType.Episode, "S1E10", "S2E1"))

    check(isNewReleaseEvent(ReleaseAlertType.Season, "S10", "S9"))
    check(!isNewReleaseEvent(ReleaseAlertType.Season, "S2", "S2"))
    check(!isNewReleaseEvent(ReleaseAlertType.Season, "S1", "S2"))

    check(isNewReleaseEvent(ReleaseAlertType.Sequel, "movie:101", null))
    check(!isNewReleaseEvent(ReleaseAlertType.Sequel, "movie:101", "movie:101"))
    check(isNewReleaseEvent(ReleaseAlertType.Sequel, "movie:99", "movie:101"))
    println("Release alert policy passed (17 checks).")
}
