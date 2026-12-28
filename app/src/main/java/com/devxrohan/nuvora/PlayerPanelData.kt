package com.devxrohan.nuvora

internal data class PlayerPanelData(
    val sources: List<StreamResult>,
    val activeSource: Int,
    val activeSourceHasPicture: Boolean,
    val failedSources: Set<Int>,
    val playedSources: Set<Int>,
    val sourceChecks: Map<Int, SourceReachability>,
    val qualityLadder: List<Int>,
    val qualityPick: Int?,
    val episodes: List<MediaEpisode>,
    val currentEpisode: MediaEpisode?,
    val catalogQuality: QualityPreference? = null,
    val addonLinkQuality: QualityPreference? = null,
) {
    fun playbackStatus(index: Int): String? = when {
        index == activeSource && activeSourceHasPicture -> "Playing"
        index == activeSource -> "Opening"
        index in failedSources -> "Failed"
        else -> null
    }

    fun reachability(index: Int): SourceReachability? {
        val checked = sourceChecks[index]
        return if (index in playedSources && checked != SourceReachability.NoRanges) SourceReachability.Reached
        else checked
    }
}
