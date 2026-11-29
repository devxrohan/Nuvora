package com.devxrohan.nuvora

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

internal data class NuvioSourceProgress(
    val total: Int,
    val finished: Int = 0,
    val failed: Int = 0,
    val streams: List<StreamResult> = emptyList(),
    val verificationRequired: Int = 0,
) {
    val running: Boolean get() = finished < total

    fun emptyMessage(): String? = when {
        running || streams.isNotEmpty() -> null
        total == 0 -> "No enabled Nuvio scraper supports this title."
        verificationRequired == total -> "These Nuvio providers require verification."
        verificationRequired > 0 -> "Some Nuvio providers require verification. No sources were found."
        failed == total -> "All Nuvio scrapers failed to finish."
        failed > 0 -> "Some Nuvio scrapers failed. The others found no sources."
        else -> "The enabled Nuvio scrapers found no sources."
    }
}

internal fun List<NuvioManifest>.sourceScrapers(kind: String): List<Pair<NuvioManifest, NuvioScraper>> =
    flatMap { repo ->
        repo.scrapers.filter { it.android && it.enabled && kind in it.supportedTypes }
            .map { repo to it }
    }

private data class ScraperResult(val streams: List<StreamResult>?, val verification: Boolean = false)

internal suspend fun <T> scanNuvioSources(
    plugins: List<T>,
    onProgress: (NuvioSourceProgress) -> Unit = {},
    resolve: suspend (T) -> List<StreamResult>,
): List<StreamResult> = coroutineScope {
    var progress = NuvioSourceProgress(plugins.size)
    onProgress(progress)
    if (plugins.isEmpty()) return@coroutineScope emptyList()

    val completed = Channel<ScraperResult>(capacity = 3)
    val queue = plugins.iterator()
    // Workers claim each scraper once. Only the consumer updates the sheet.
    val queueLock = Any()
    repeat(minOf(plugins.size, 3)) {
        launch {
            while (true) {
                val next = synchronized(queueLock) { if (queue.hasNext()) queue.next() else return@launch }
                val rows = try {
                    ScraperResult(supervisorScope { async { resolve(next) }.await() })
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    ScraperResult(null)
                } catch (failure: Exception) {
                    ScraperResult(null, failure is ProviderIssueException && failure.issue == ProviderIssue.Verification)
                }
                completed.send(rows)
            }
        }
    }

    val unique = LinkedHashMap<Pair<String, Map<String, String>>, StreamResult>()
    repeat(plugins.size) {
        val result = completed.receive()
        val previousSize = unique.size
        result.streams.orEmpty().forEach { stream -> unique.putIfAbsent(stream.url to stream.headers, stream) }
        progress = progress.copy(
            finished = progress.finished + 1,
            failed = progress.failed + if (result.streams == null) 1 else 0,
            verificationRequired = progress.verificationRequired + if (result.verification) 1 else 0,
            streams = if (previousSize == unique.size) progress.streams else unique.values.toList(),
        )
        onProgress(progress)
    }
    progress.streams
}
