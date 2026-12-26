package com.devxrohan.nuvora

import android.content.Context
import android.os.SystemClock
import com.devxrohan.nuvora.javascript.JavaScriptHost
import com.devxrohan.nuvora.javascript.QuickJsRuntime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray

private val nuvioWorkers = NuvioWorkerPool()
private val nuvioHttpSlots = Semaphore(8)

internal class NuvioRuntime(context: Context) {
    private val app = context.applicationContext
    private val polyfill by lazy { app.assets.open("extensions/nuvio_polyfill.js").bufferedReader().use { it.readText() } }
    private val js by lazy { QuickJsRuntime() }
    private data class SourceKey(
        val scraper: NuvioScraper, val scriptHash: Int, val title: String, val season: Int?,
        val episode: Int?, val settings: String, val catalogKey: String,
    )
    private data class CachedSources(val expires: Long, val streams: List<StreamResult>)
    private val sourceCache = android.util.LruCache<SourceKey, CachedSources>(100)
    private val diagnosticReports = android.util.LruCache<String, String>(120)
    fun diagnosticReport(scraperId: String): String? = diagnosticReports.get(scraperId)
    private val sourceRequests = RequestCoalescer<Pair<SourceKey, Boolean>, List<StreamResult>>()

    suspend fun sources(code: String, scraper: NuvioScraper, item: TmdbTitle, season: Int?, episode: Int?,
                        settings: JSONObject, tmdbKey: String, refresh: Boolean = false, log: DiscoveryLog? = null): List<StreamResult> {
        val scan = currentCoroutineContext()[ProviderScanSession]
        val force = refresh || scan?.forceRefresh == true
        val key = SourceKey(scraper, code.hashCode(), item.key, season, episode, settings.toString(), tmdbKey)
        return sourceRequests.await(key to force) {
            if (force) sourceCache.remove(key)
            val cached = sourceCache.get(key)?.takeIf { it.expires > SystemClock.elapsedRealtime() }
            cached?.streams ?: loadSources(code, scraper, item, season, episode, settings, tmdbKey, log).also { streams ->
                val ttl = when {
                    streams.isEmpty() -> 30_000L
                    streams.any(StreamResult::mayExpireQuickly) -> 75_000L
                    else -> 180_000L
                }
                sourceCache.put(key, CachedSources(SystemClock.elapsedRealtime() + ttl, streams))
            }
        }
    }

    private suspend fun loadSources(code: String, scraper: NuvioScraper, item: TmdbTitle, season: Int?, episode: Int?,
                                    settings: JSONObject, tmdbKey: String, log: DiscoveryLog?): List<StreamResult> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val id = item.playbackTmdbId ?: throw IOException("TMDB mapping is unavailable")
            val type = normalizeNuvioType(item.kind)
            val arguments = listOf(JSONObject.quote(id.toString()), JSONObject.quote(type),
                season?.toString() ?: "undefined", episode?.toString() ?: "undefined").joinToString(", ")
            diagnosticReports.remove(scraper.id)
            android.util.Log.d("NuvoraScraper", "${scraper.id}: starting $type scraper; catalog=${if (tmdbKey.isNotBlank()) "configured" else if ((BuildConfig.TMDB_FALLBACK_URL.isNotBlank() || BuildConfig.TMDB_API_KEY.isNotBlank())) "fallback" else "missing"}")
            val body = """
                (async function() {
                    const exported = module.exports && (module.exports.default || module.exports);
                    const owner = exported && typeof exported.getStreams === 'function' ? exported : module.exports;
                    const getStreams = owner && owner.getStreams || (typeof exported === 'function' ? exported : globalThis.getStreams);
                    if (typeof getStreams !== 'function') throw new Error('getStreams not found');
                    const result = await getStreams.call(owner, $arguments);
                    return { streams: Array.isArray(result) ? result :
                        Array.isArray(result && result.streams) ? result.streams :
                        Array.isArray(result && result.sources) ? result.sources :
                        Array.isArray(result && result.links) ? result.links : result ? [result] : [] };
                })()
            """.trimIndent()
            val result = try {
                evaluate(code, scraper, settings, tmdbKey, body)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.w("NuvoraScraper", "${scraper.id}: ${redactAppLog(failure.message.orEmpty())}")
                throw failure
            }
            val rows = result.optJSONArray("streams")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    when (val value = array.opt(index)) {
                        is JSONObject -> value
                        is String -> JSONObject().put("url", value)
                        else -> null
                    }
                }
            }.orEmpty()
            val variants = rows.flatMap(::nuvioStreamVariants)
            val streams = variants.mapNotNull { stream ->
                val address = stream.text("url")
                val url = address?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
                    ?: address?.takeIf { TorrentSelection.fromMagnet(it) != null }
                    ?: stream.text("infoHash")?.let(::normalizeTorrentInfoHash)?.let { hash ->
                        val file = stream.optInt("fileIdx", -1).takeIf { it >= 0 }
                        "magnet:?xt=urn:btih:$hash" + (file?.let { "&so=$it" } ?: "")
                    }
                    ?: return@mapNotNull null
                val label = listOfNotNull(stream.text("name") ?: stream.text("title") ?: scraper.name,
                    stream.text("size"), stream.text("language")).distinct().joinToString(" · ")
                val subtitles = stream.objects("subtitles").mapNotNull { row ->
                    val address = row.text("url")?.toHttpUrlOrNull()
                        ?.takeIf { it.username.isEmpty() && it.password.isEmpty() } ?: return@mapNotNull null
                    val lang = row.text("language") ?: row.text("lang")
                    SubtitleFile(address.toString(), row.text("name") ?: row.text("label") ?: lang ?: "Subtitle", lang,
                        row.stringMap("headers").validMediaRequestHeaders())
                }
                StreamResult.from(JSONObject(stream.toString()).put("url", url)
                    .put("source", label).put("providerName", scraper.name))
                    .copy(subtitles = subtitles, addonOrigin = "nuvio:${scraper.id}", formatHint = listOfNotNull(
                        stream.text("description"), stream.text("title"), stream.text("quality"), stream.text("audio"),
                        stream.text("filename"), stream.text("codec"), stream.text("videoCodec"), stream.text("audioCodec"), stream.text("hdr")
                    ).joinToString(" ").take(512), linkDetails = sourceLinkDetails(stream, scraper.name))
            }
            if (log != null && variants.size > streams.size) {
                log.record(scraper.name, "Rejected: " + (variants.size - streams.size) + " · Missing or invalid media URL")
            }
            val report = result.text("_httpReport")
            if (!report.isNullOrBlank()) diagnosticReports.put(scraper.id, report)
            android.util.Log.d("NuvoraScraper", "${scraper.id}: ${rows.size} rows, ${streams.size} usable links${report?.let { "; $it" }.orEmpty()}")
            streams
        }

    suspend fun settings(code: String, scraper: NuvioScraper, settings: JSONObject, tmdbKey: String): List<JSONObject> {
        val body = """
            (async function() {
                const exported = module.exports && (module.exports.default || module.exports);
                const handler = exported && exported.onSettings || module.exports && module.exports.onSettings || globalThis.onSettings;
                return { layout: typeof handler === 'function' ? await handler.call(exported) || [] : [] };
            })()
        """.trimIndent()
        return evaluate(code, scraper, settings, tmdbKey, body).objects("layout")
    }

    private suspend fun evaluate(code: String, scraper: NuvioScraper, settings: JSONObject, tmdbKey: String, body: String): JSONObject = nuvioWorkers.run {
        val timeout = 60_000
        val deadline = SystemClock.elapsedRealtime() + timeout
        val dom = NuvioDom()
        val fallbackCatalog = tmdbKey.isBlank() &&
            (BuildConfig.TMDB_API_KEY.isNotBlank() || BuildConfig.TMDB_FALLBACK_URL.isNotBlank())
        val scraperCatalogKey = if (fallbackCatalog) NUVIO_CATALOG_MARKER else tmdbKey
        val http = ExtensionHttp(useCatalogFallback = fallbackCatalog)
        val verification = AtomicBoolean()
        val fetchJob = SupervisorJob(currentCoroutineContext()[Job])
        val fetchScope = CoroutineScope(fetchJob + Dispatchers.IO)
        val scraperSlots = Semaphore(3)
        val pending = AtomicInteger()
        val completed = ConcurrentLinkedQueue<JSONObject>()
        val statuses = ConcurrentHashMap<String, AtomicInteger>()
        fun countStatus(label: String) {
            statuses.computeIfAbsent(label) { AtomicInteger() }.incrementAndGet()
        }
        fun httpReport() = statuses.entries.sortedBy { it.key }.joinToString(", ") { "${it.key} ×${it.value.get()}" }
        val host = JavaScriptHost { channel, bytes ->
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            val response = try {
                when {
                    SystemClock.elapsedRealtime() >= deadline -> JSONObject().put("error", "Scraper timed out")
                    channel == "nuvio_fetch" -> {
                        pending.incrementAndGet()
                        fetchScope.launch {
                            val reply = JSONObject().put("id", request.opt("id"))
                            try {
                                val payload = scraperSlots.withPermit {
                                    nuvioHttpSlots.withPermit { http.fetch(request, deadline) }
                                }
                                val requestHost = request.text("url")?.toHttpUrlOrNull()?.host
                                val stage = if (requestHost == "api.themoviedb.org") "Catalog" else "Provider"
                                countStatus("$stage HTTP ${payload.optInt("status")}")
                                if (payload.optBoolean("verificationRequired")) verification.set(true)
                                reply.put("payload", payload)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                countStatus("Network error")
                                reply.put("error", error.message ?: "Network request failed")
                            } finally {
                                completed.add(reply)
                                pending.decrementAndGet()
                            }
                        }
                        JSONObject()
                    }
                    channel == "nuvio_fetch_poll" -> {
                        val remaining = pending.get()
                        val replies = JSONArray()
                        while (true) replies.put(completed.poll() ?: break)
                        JSONObject().put("pending", remaining).put("responses", replies)
                    }
                    channel == "nuvio_cf_solve" -> {
                        verification.set(true)
                        JSONObject().put("error", ProviderIssue.Verification.message)
                    }
                    channel == "nuvio_crypto" -> JSONObject().put("raw", NuvioCrypto.handle(request))
                    channel.startsWith("nuvio_dom_") -> JSONObject().put("raw", dom.handle(channel, request))
                    else -> JSONObject().put("error", "This bridge operation is unavailable")
                }
            } catch (error: Exception) {
                JSONObject().put("error", error.message ?: "Bridge operation failed")
            }
            response.toString().toByteArray(Charsets.UTF_8)
        }
        val shim = """
            globalThis.sendMessage = function(channel, message) {
                if (channel === 'nuvio_log') return null;
                const request = JSON.parse(message);
                const reply = JSON.parse(__nuvoraHost(channel, message));
                if (channel === 'nuvio_fetch' && !reply.error) return null;
                if (channel === 'nuvio_fetch' || channel === 'nuvio_cf_solve') {
                    Promise.resolve().then(() => __nuvio_settle(request.id, reply.payload || null, reply.error || null));
                    return null;
                }
                if (reply.error) throw new Error(reply.error);
                if (typeof reply.raw === 'string') return reply.raw;
                return JSON.stringify(reply.payload || {});
            };
        """.trimIndent()
        val bootstrap = polyfill.replace("__NUVIO_SCRAPER_ID__", JSONObject.quote(scraper.id))
            .replace("__NUVIO_SETTINGS__", settings.toString())
            .replace("__NUVIO_TMDB_KEY__", JSONObject.quote(scraperCatalogKey))
        val poll = """
            const originalTick = globalThis.__nuvio_tick;
            globalThis.__nuvio_tick = function() {
                const result = JSON.parse(__nuvoraHost('nuvio_fetch_poll', '{}'));
                for (const reply of result.responses) {
                    __nuvio_settle(reply.id, reply.payload || null, reply.error || null);
                }
                const delay = originalTick();
                if (result.responses.length) return 0;
                if (result.pending > 0) return delay < 0 ? 15 : Math.min(delay, 15);
                return delay;
            };
        """.trimIndent()
        val wrapped = "$shim\n$bootstrap\n$poll\nvar module = { exports: {} }; var exports = module.exports;\n(function(){\n$code\nif (typeof getStreams === \"function\" && module.exports && typeof module.exports.getStreams !== \"function\") module.exports.getStreams = getStreams;\nif (typeof onSettings === \"function\" && module.exports && typeof module.exports.onSettings !== \"function\") module.exports.onSettings = onSettings;\n})();\n$body"
        val result = try {
            js.evaluate(wrapped, timeout, host) as? JSONObject ?: throw IOException("Invalid scraper response")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (verification.get()) throw ProviderIssueException(ProviderIssue.Verification)
            throw failure
        } finally {
            fetchJob.cancel()
        }
        if (verification.get() && (result.optJSONArray("streams")?.length() ?: 0) == 0 &&
            (result.optJSONArray("layout")?.length() ?: 0) == 0) {
            throw ProviderIssueException(ProviderIssue.Verification)
        }
        result.put("_httpReport", httpReport())
    }

}


private fun nuvioStreamVariants(stream: JSONObject): List<JSONObject> {
    val variants = mutableListOf<JSONObject>()
    val qualities = stream.optJSONObject("qualities")
    fun add(raw: Any?, quality: String?) {
        val row = JSONObject(stream.toString())
        when (raw) {
            is String -> row.put("url", raw)
            is JSONObject -> raw.keys().forEach { key -> row.put(key, raw.get(key)) }
            else -> return
        }
        if (quality != null && (raw !is JSONObject || !raw.has("quality"))) row.put("quality", quality)
        val fields = listOf("url", "link", "stream", "file", "externalUrl", "streamUrl")
        val embedded = fields.firstNotNullOfOrNull { field ->
            row.optJSONObject(field)?.takeIf { it.opt("url") is String }
        }
        val address = if (raw is String) raw else fields.firstNotNullOfOrNull { field ->
            when (val value = row.opt(field)) {
                is String -> value.takeIf(String::isNotBlank)
                is JSONObject -> (value.opt("url") as? String)?.takeIf(String::isNotBlank)
                else -> null
            }
        }
        embedded?.keys()?.forEach { field -> row.put(field, embedded.get(field)) }
        val hints = row.optJSONObject("behaviorHints")
        val headers = row.stringMap("requestHeaders") +
            hints?.stringMap("headers").orEmpty() +
            hints?.optJSONObject("proxyHeaders")?.stringMap("request").orEmpty() +
            stream.stringMap("headers") + row.stringMap("headers")
        if (headers.isNotEmpty()) row.put("headers", JSONObject(headers))
        val resolved = address ?: hints?.text("directUrl") ?: hints?.text("url")
        if (resolved == null && row.text("infoHash") == null) return
        if (resolved != null) row.put("url", resolved.trim()) else row.remove("url")
        variants += row
    }
    if (qualities != null) {
        qualities.keys().forEach { quality ->
            val entries = qualities.opt(quality)
            if (entries is org.json.JSONArray) repeat(entries.length()) { add(entries.opt(it), quality) }
            else add(entries, quality)
        }
    }
    stream.optJSONArray("qualities")?.let { entries ->
        repeat(entries.length()) { add(entries.opt(it), null) }
    }
    add(stream, null)
    return variants
}
