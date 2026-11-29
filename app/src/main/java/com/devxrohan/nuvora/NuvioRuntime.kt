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

private val nuvioWorkers = NuvioWorkerPool()

internal class NuvioRuntime(context: Context) {
    private val app = context.applicationContext
    private val http = ExtensionHttp()
    private val polyfill by lazy { app.assets.open("extensions/nuvio_polyfill.js").bufferedReader().use { it.readText() } }
    private val js by lazy { QuickJsRuntime() }

    suspend fun sources(code: String, scraper: NuvioScraper, item: TmdbTitle, season: Int?, episode: Int?,
                        settings: JSONObject, tmdbKey: String): List<StreamResult> {
        val id = item.playbackTmdbId ?: throw IOException("TMDB mapping is unavailable")
        val arguments = listOf(JSONObject.quote(id.toString()), JSONObject.quote(item.kind),
            season?.toString() ?: "undefined", episode?.toString() ?: "undefined").joinToString(", ")
        val body = """
            (async function() {
                const getStreams = module.exports && module.exports.getStreams || globalThis.getStreams;
                if (typeof getStreams !== 'function') throw new Error('getStreams not found');
                return { streams: await getStreams($arguments) || [] };
            })()
        """.trimIndent()
        val result = evaluate(code, scraper, settings, tmdbKey, body)
        return result.objects("streams").mapNotNull { stream ->
            val url = stream.text("url")?.toHttpUrlOrNull() ?: return@mapNotNull null
            StreamResult.from(JSONObject(stream.toString()).put("url", url.toString())
                .put("source", stream.text("name") ?: scraper.name).put("providerName", scraper.name))
        }
    }

    suspend fun settings(code: String, scraper: NuvioScraper, settings: JSONObject, tmdbKey: String): List<JSONObject> {
        val body = """
            (async function() {
                const handler = module.exports && module.exports.onSettings || globalThis.onSettings;
                return { layout: typeof handler === 'function' ? await handler() || [] : [] };
            })()
        """.trimIndent()
        return evaluate(code, scraper, settings, tmdbKey, body).objects("layout")
    }

    private suspend fun evaluate(code: String, scraper: NuvioScraper, settings: JSONObject, tmdbKey: String, body: String): JSONObject = nuvioWorkers.run {
        val timeout = 30_000
        val deadline = SystemClock.elapsedRealtime() + timeout
        val dom = NuvioDom()
        val verification = AtomicBoolean()
        val host = JavaScriptHost { channel, bytes ->
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            val response = try {
                when {
                    SystemClock.elapsedRealtime() >= deadline -> JSONObject().put("error", "Scraper timed out")
                    channel == "nuvio_fetch" -> {
                        val payload = http.fetch(request, deadline)
                        if (payload.optBoolean("verificationRequired")) verification.set(true)
                        JSONObject().put("payload", payload)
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
            .replace("__NUVIO_TMDB_KEY__", JSONObject.quote(tmdbKey))
        val wrapped = "$shim\n$bootstrap\nvar module = { exports: {} }; var exports = module.exports;\n(function(){\n$code\n})();\n$body"
        val result = try {
            js.evaluate(wrapped, timeout, host) as? JSONObject ?: throw IOException("Invalid scraper response")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (verification.get()) throw ProviderIssueException(ProviderIssue.Verification)
            throw failure
        }
        if (verification.get() && (result.optJSONArray("streams")?.length() ?: 0) == 0 &&
            (result.optJSONArray("layout")?.length() ?: 0) == 0) {
            throw ProviderIssueException(ProviderIssue.Verification)
        }
        result
    }

}
