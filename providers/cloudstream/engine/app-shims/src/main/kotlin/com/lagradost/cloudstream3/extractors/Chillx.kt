// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.extractors

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import dev.devxrohan.cs3engine.host.HostHooks

/**
 * the upstream host's library dropped this extractor in November 2025, its sites gone and the keys it
 * decoded with no longer published. Plugins built before then still register it, or extend it for
 * a site of their own, so it stays as an extractor that finds no links.
 */
open class Chillx : ExtractorApi() {
    override val name = "Chillx"
    override val mainUrl = "https://chillx.top"
    override val requiresReferer = true

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        HostHooks.log("$name: CloudStream no longer has the Chillx extractor, so $url gives no links")
    }
}
