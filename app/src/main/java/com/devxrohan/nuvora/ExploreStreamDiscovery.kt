package com.devxrohan.nuvora

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal class ExploreDiscoveryCache {
    private val results = android.util.LruCache<List<Any?>, DiscoveryResult>(24)
    val providerScans = android.util.LruCache<ProviderLinkKey, ProviderLinkScan>(12)

    fun read(key: List<Any?>): DiscoveryResult? = results.get(key)?.takeIf {
        android.os.SystemClock.elapsedRealtime() - it.savedAt < 10 * 60_000L
    }

    fun write(key: List<Any?>, result: DiscoveryResult) { results.put(key, result) }

}

internal data class DiscoveryResult(
    val streams: List<StreamResult>,
    val savedAt: Long = android.os.SystemClock.elapsedRealtime(),
)

internal val LocalExploreDiscoveryCache = staticCompositionLocalOf<ExploreDiscoveryCache> {
    error("Explore discovery requires a session cache")
}

internal fun catalogSourceEpisode(season: TmdbSeason, episode: TmdbEpisode) = MediaEpisode(
    name = episode.name, url = "${season.number}:${episode.number}", season = season.number, episode = episode.number,
    description = episode.overview, posterUrl = episode.still, headers = emptyMap(), rating = null,
    runtime = episode.runtime, airDate = episode.airDate, airedAt = null, dubStatus = DubStatus.none,
    playbackPolicy = null, streams = emptyList(),
)

internal suspend fun discoverNuvioLinks(
    store: NuvioRepository, runtime: NuvioRuntime, scrapers: List<Pair<NuvioManifest, NuvioScraper>>,
    mapped: TmdbTitle, target: MediaEpisode?, key: String, workers: Int = NUVIO_SCAN_WORKERS,
    log: DiscoveryLog? = null,
    budget: CatalogSearchBudget? = null,
    report: (NuvioSourceProgress) -> Unit,
): List<StreamResult> = scanNuvioSources(scrapers, onProgress = report, workers = workers) { (repo, scraper) ->
    log?.record(scraper.name, "Searching")
    try {
        suspend fun load() = runtime.sources(store.code(repo, scraper), scraper, mapped, target?.season, target?.episode,
            store.options(repo, scraper), key, log = log)
        val sources = if (budget == null) load() else budget.run {
            withTimeoutOrNull(25_000L) { load() }.orEmpty()
        }
        sources.also { log?.result(scraper.name, it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        log?.failure(scraper.name, "Extraction", error)
        throw error
    }
}

internal suspend fun resolveStremioMedia(
    title: TmdbTitle, item: MediaItem, owner: InstalledAddon, artwork: TmdbService, apiKey: String, language: String,
): AddonMedia? {
    val episodic = item.kind !in setOf(MediaKind.movie, MediaKind.livestream)
    val mapped = if (title.playbackTmdbId?.let { it > 0 } != true && item.imdbId == null) {
        try { artwork.resolveNuvioTitle(title, apiKey) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    } else title
    val imdb = item.imdbId ?: mapped?.let {
        try { artwork.catalogImdbId(it, apiKey, language) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    val tmdb = mapped?.playbackTmdbId?.takeIf { it > 0 } ?: item.tmdbId?.takeIf { it > 0 }
    val id = imdb ?: tmdb?.let { "tmdb:$it" } ?: title.id.takeIf { title.anilist && it > 0 }?.let { "anilist:$it" }
    if (id == null) return null
    return AddonMedia(owner, if (!episodic) "movie" else if (title.anilist && imdb == null && tmdb == null) "anime" else "series",
        id, item.copy(imdbId = imdb, tmdbId = tmdb))
}

internal data class DetailDiscovery(
    val nuvio: NuvioRepository,
    val runtime: NuvioRuntime,
    val addons: AddonRepository,
    val artwork: TmdbService,
    val settings: SettingsState,
    val providers: List<ProviderRef>,
    val providerCatalog: ProviderCatalog,
    val scope: kotlinx.coroutines.CoroutineScope,
    val providerStore: ProviderRepository,
) {
    suspend fun providersForLinks(): DetailDiscovery {
        providerStore.restore()
        val installed = providerStore.registeredProviders()
            .sortedByDescending { providerStore.providerUsage(it.key) }
        return copy(providers = installed)
    }
}

internal fun MediaItem.discoveryTitle(): TmdbTitle = TmdbTitle(
    tmdbId ?: 0, if (kind == MediaKind.movie) "movie" else "tv", title,
    posterUrl, bannerUrl, year?.toString().orEmpty(), description.orEmpty(), imdbId,
)
