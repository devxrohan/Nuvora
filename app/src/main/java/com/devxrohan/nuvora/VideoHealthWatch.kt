package com.devxrohan.nuvora

import com.lingjhf.vlc_player.NativeMediaStats

internal enum class VideoHealth { Healthy, Absent, Overwhelmed }

internal data class VideoHealthReading(val health: VideoHealth, val lostPictures: Int, val smoothness: PlaybackSmoothness)

private const val VIDEO_HEALTH_WINDOW_MS = 8_000L
private const val STARVED_RATE_WINDOW_MS = 5_000L
private const val VIDEO_STARVED_AFTER_MS = 3_000L

internal class VideoHealthWatch {
    private var baseline: NativeMediaStats? = null
    private var startedAtMs = 0L

    fun reset() {
        baseline = null
    }

    fun sample(stats: NativeMediaStats, nowMs: Long): VideoHealthReading? {
        if (!stats.available) {
            reset()
            return null
        }
        val previous = baseline
        if (previous == null || stats.displayedPictures < previous.displayedPictures ||
            stats.lostPictures < previous.lostPictures
        ) {
            baseline = stats
            startedAtMs = nowMs
            return null
        }
        if (nowMs - startedAtMs < VIDEO_HEALTH_WINDOW_MS) return null

        val displayed = stats.displayedPictures - previous.displayedPictures
        val lost = stats.lostPictures - previous.lostPictures
        val total = displayed.toLong() + lost
        val smoothness = classifySmoothness(previous, stats, nowMs - startedAtMs)
        baseline = stats
        startedAtMs = nowMs
        val health = when {
            displayed == 0 -> VideoHealth.Absent
            total >= 50 && lost.toDouble() / total >= 0.3 -> VideoHealth.Overwhelmed
            else -> VideoHealth.Healthy
        }
        return VideoHealthReading(health, lost, smoothness)
    }
}

/** Adaptive streams may continue playing audio after their video segments stop arriving. */
internal class StarvedVideoWatch {
    private data class PictureSample(val positionMs: Long, val decoded: Int)
    private val recent = ArrayDeque<PictureSample>()
    private var lastPositionMs: Long? = null
    private var rate: Double? = null

    fun sample(decoded: Int, positionMs: Long, running: Boolean, remainingMs: Long?): Long? {
        val lastPosition = lastPositionMs
        val lastPicture = recent.lastOrNull()
        val jumped = lastPosition != null && (positionMs < lastPosition || positionMs - lastPosition > 5_000)
        if (jumped || (lastPicture != null && decoded < lastPicture.decoded)) reset()
        lastPositionMs = positionMs

        if (recent.isEmpty() || decoded > recent.last().decoded) {
            recent.addLast(PictureSample(positionMs, decoded))
            while (positionMs - recent.first().positionMs > STARVED_RATE_WINDOW_MS) recent.removeFirst()
            val first = recent.first()
            val spanMs = positionMs - first.positionMs
            if (spanMs >= 1_000) rate = (decoded - first.decoded) * 1000.0 / spanMs
            return null
        }

        val pictureAt = recent.last().positionMs
        if (!running || (rate ?: 0.0) < 2.0 || (remainingMs != null && remainingMs <= 5_000)) return null
        return pictureAt.takeIf { positionMs - it >= VIDEO_STARVED_AFTER_MS }
    }

    fun reset() {
        recent.clear()
        lastPositionMs = null
        rate = null
    }
}
