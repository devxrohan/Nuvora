// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.utils.downloader

import com.fasterxml.jackson.annotation.JsonProperty

object DownloadObjects {
    /** Where a person left off in a title, for the app's continue-watching row. */
    data class ResumeWatching(
        @JsonProperty("parentId") val parentId: Int,
        @JsonProperty("episodeId") val episodeId: Int?,
        @JsonProperty("episode") val episode: Int?,
        @JsonProperty("season") val season: Int?,
        @JsonProperty("updateTime") val updateTime: Long,
        @JsonProperty("isFromDownload") val isFromDownload: Boolean,
    )
}
