package com.devxrohan.nuvora

import com.lingjhf.vlc_player.NativeMediaStats

internal enum class PlaybackSmoothness { Fine, DecoderBehind, SourceCorrupt, SourceDiscontinuous, OutputStalled, Unknown }

internal fun classifySmoothness(previous: NativeMediaStats, current: NativeMediaStats, elapsedMs: Long): PlaybackSmoothness {
    if (!previous.available || !current.available || elapsedMs <= 0) return PlaybackSmoothness.Unknown
    val displayed = current.displayedPictures - previous.displayedPictures
    val lost = current.lostPictures - previous.lostPictures
    val decoded = current.decodedVideo - previous.decodedVideo
    if (displayed < 0 || lost < 0 || decoded < 0) return PlaybackSmoothness.Unknown
    return when {
        current.demuxCorrupted > previous.demuxCorrupted -> PlaybackSmoothness.SourceCorrupt
        current.demuxDiscontinuity > previous.demuxDiscontinuity -> PlaybackSmoothness.SourceDiscontinuous
        decoded >= 50 && displayed == 0 -> PlaybackSmoothness.OutputStalled
        displayed.toLong() + lost < 50 -> PlaybackSmoothness.Unknown
        lost.toDouble() / (displayed.toLong() + lost) >= .05 -> PlaybackSmoothness.DecoderBehind
        else -> PlaybackSmoothness.Fine
    }
}
