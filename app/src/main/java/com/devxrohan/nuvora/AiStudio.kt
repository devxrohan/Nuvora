package com.devxrohan.nuvora

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal class AiStudio(private val store: AiStudioStore, private val catalog: TmdbService) {
    private val client = AppNetwork.builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(45, TimeUnit.SECONDS).build()
    private val requests = Mutex()
    private val catalogDiscovery = StudioCatalog(catalog)
    private val generationNotice = MutableStateFlow<String?>(null)
    val notice = generationNotice.asStateFlow()
    private val cooldowns = StudioCooldowns()
    private data class PromptKey(
        val request: StudioRequest, val options: StudioPreferences, val credentialHash: Int,
        val catalogKeyHash: Int, val taste: List<Pair<String, Int?>>,
    )
    private data class CachedPrompt(val key: PromptKey, val shelf: StudioShelf, val expiresAt: Long)
    private var cachedPrompt: CachedPrompt? = null

    suspend fun generate(request: StudioRequest, library: StudioLibrary, tmdbKey: String, force: Boolean = false): StudioShelf = requests.withLock {
        val options = store.settings.value
        generationNotice.value = null
        val cacheKey = PromptKey(request, options, store.credential(options.provider).orEmpty().hashCode(),
            tmdbKey.hashCode(), library.taste.map { it.title to it.year })
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && request.mode == StudioMode.Prompt) {
            cachedPrompt?.takeIf { it.key == cacheKey && now < it.expiresAt }?.let {
                store.keepDraft(it.shelf)
                return@withLock it.shelf
            }
        }
        val result = if (request.mode == StudioMode.Prompt && options.provider != StudioProvider.Catalog && options.configured) {
            try {
                generateShelf(request, library.taste, tmdbKey)
            } catch (failure: StudioHttpError) {
                if (failure.code !in setOf(402, 404, 408, 429, 500, 502, 503, 504, 529)) throw failure
                val fallback = catalogDiscovery.generate(request, library, tmdbKey)
                generationNotice.value = "Showing catalog recommendations while ${options.provider.label} recovers (HTTP ${failure.code})."
                fallback
            } catch (failure: IOException) {
                val fallback = catalogDiscovery.generate(request, library, tmdbKey)
                generationNotice.value = "Showing catalog recommendations while ${options.provider.label} reconnects."
                fallback
            } catch (failure: StudioNoRecommendations) {
                val fallback = catalogDiscovery.generate(request, library, tmdbKey)
                generationNotice.value = "Showing catalog recommendations because ${options.provider.label} did not return verified titles."
                fallback
            }
        } else catalogDiscovery.generate(request, library, tmdbKey)
        if (request.mode == StudioMode.Prompt && generationNotice.value == null) {
            cachedPrompt = CachedPrompt(cacheKey, result, android.os.SystemClock.elapsedRealtime() + 180_000L)
        }
        result.also(store::keepDraft)
    }

    suspend fun refreshDaily(library: StudioLibrary, tmdbKey: String, force: Boolean = false) {
        val options = store.settings.value
        if (!hasTmdbCatalog(tmdbKey) || (!force && !options.daily)) return
        if (!requests.tryLock()) {
            if (force) error("Another AI request is running. Try again when it finishes.")
            return
        }
        val today = LocalDate.now().toString()
        try {
            val previous = store.shelves.value.firstOrNull { it.id == DailyStudioShelf }
            if (!force && (previous?.updatedAt.isToday() || !store.beginDailyAttempt(today))) return
            val previousPicks = previous?.picks.orEmpty()
            val previousKeys = previousPicks.mapTo(hashSetOf()) { it.title.key }
            val dailyMode = if (options.personalize && library.taste.isNotEmpty()) StudioMode.Mix else StudioMode.Unwatched
            val request = StudioRequest("", StudioFormat.Mixed, 10, dailyMode)
            val dailyLibrary = if (options.personalize) library else library.copy(saved = emptyList())
            val updated = if (options.provider == StudioProvider.Catalog || !options.configured) {
                catalogDiscovery.generate(request, dailyLibrary, tmdbKey, previousKeys)
            } else {
                val avoid = previousPicks.joinToString(", ") { it.title.title }
                tmdbLookup { generateShelf(request.copy(prompt =
                    "Make a varied daily selection, and avoid repeating these titles: $avoid"), dailyLibrary.taste, tmdbKey) }
                    ?: catalogDiscovery.generate(request, dailyLibrary, tmdbKey, previousKeys)
            }
            if (!force && !store.settings.value.daily) return
            store.save(updated.copy(id = DailyStudioShelf, name = "Daily picks", pinned = previous?.pinned ?: true))
        } catch (cancelled: CancellationException) {
            if (!force) store.cancelDailyAttempt(today)
            throw cancelled
        } finally {
            requests.unlock()
        }
    }

    suspend fun refreshForYou(library: StudioLibrary, tmdbKey: String) {
        if (!hasTmdbCatalog(tmdbKey) || library.taste.isEmpty() || !requests.tryLock()) return
        val today = LocalDate.now().toString()
        try {
            val previous = store.shelves.value.firstOrNull { it.id == ForYouStudioShelf }
            if (previous?.updatedAt.isToday() || !store.beginDailyAttempt(today, ForYouStudioShelf)) return
            val options = store.settings.value
            val request = StudioRequest("Recommend titles based on my viewing taste. Exclude titles I already watched or saved.", StudioFormat.Mixed, 12, StudioMode.Mix)
            val exclusions = library.taste.mapNotNull { it.toTmdbTitle()?.key }.toSet()
            val result = if (options.provider != StudioProvider.Catalog && options.configured && options.personalize) {
                tmdbLookup { generateShelf(request, library.taste, tmdbKey) }
                    ?.let { shelf -> shelf.copy(picks = shelf.picks.filterNot { it.title.key in exclusions }) }
                    ?.takeIf { it.picks.isNotEmpty() }
            } else null
            val shelf = result ?: run {
                val seeds = library.taste.mapNotNull { it.toTmdbTitle() }.filterNot { it.anilist }
                    .distinctBy(TmdbTitle::key).take(3)
                val all = coroutineScope {
                    seeds.map { seed -> async {
                        tmdbLookup { catalog.recommendations(seed, tmdbKey, "en-US") }.orEmpty()
                    } }.awaitAll().flatten()
                }
                val picks = all.groupBy { it.key }.values.sortedByDescending { it.size }
                    .map { it.first() }.filterNot { it.key in exclusions }.take(24)
                    .map { StudioPick(it, null, "Based on your viewing taste") }
                if (picks.isEmpty()) return
                StudioShelf.draft("For You", request, picks)
            }
            store.save(shelf.copy(id = ForYouStudioShelf, name = "For You", pinned = previous?.pinned ?: true))
        } catch (cancelled: CancellationException) {
            store.cancelDailyAttempt(today, ForYouStudioShelf)
            throw cancelled
        } finally {
            requests.unlock()
        }
    }

    private fun Long?.isToday(): Boolean = this != null &&
        java.time.Instant.ofEpochMilli(this).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

    private suspend fun generateShelf(request: StudioRequest, taste: List<MediaItem>, tmdbKey: String): StudioShelf = coroutineScope {
        check(hasTmdbCatalog(tmdbKey)) { "Set up a TMDB key to verify titles and load posters." }
        val settings = store.settings.value
        val key = store.credential(settings.provider).orEmpty()
        check(settings.configured) { "Connect an AI provider in AI Studio settings." }
        val seeds = taste.takeIf { settings.personalize }.orEmpty().asSequence()
            .filter { it.kind in setOf(MediaKind.movie, MediaKind.series, MediaKind.anime) }
            .distinctBy { it.title to it.year }.take(12)
            .joinToString("\n") { it.title.take(100) + (it.year?.let { year -> " ($year)" } ?: "") }
        val suggest = "Return ${request.count} real titles. ${request.format.instruction} " +
            "Use each title's original release year (first season for series). Recommend titles that satisfy the request. " +
            "Omit a title mentioned as a comparison unless explicitly requested. " +
            "Rate how well each title fits on a 0 to 100 scale and explain its match in one concise sentence. " +
            "Use the optional viewing taste only to break ties. Never claim that a title is playable or available on a service. " +
            "Provide a short name for the row. Reply in the user's language where possible."
        val message = JSONObject().put("request", request.prompt.take(800)).put("viewing_taste", seeds).toString()
        val response = completeWithCooldown(settings.provider, key, settings.model, settings.endpoint, suggest, message)
        val proposals = response.objects("picks").distinctBy { Triple(it.text("title"), it.text("kind"), it.optInt("year")) }.take(24)
        val lookup = Semaphore(4)
        val picks = proposals.map { proposal ->
            async {
                lookup.withPermit { verifiedPick(proposal, request.format, tmdbKey) }
            }
        }.awaitAll().filterNotNull().distinctBy { it.title.key }.sortedByDescending { it.match ?: -1 }
        if (picks.isEmpty()) throw StudioNoRecommendations("None of those titles could be confirmed in TMDB.")
        val completed = tmdbLookup { catalogDiscovery.complete(request, request.format, picks, tmdbKey) }
            ?: picks.take(request.count.coerceIn(4, 16))
        StudioShelf.draft(response.optString("name").trim().take(60).ifBlank { "AI picks" }, request, completed)
    }

    private suspend fun verifiedPick(proposal: JSONObject, format: StudioFormat, tmdbKey: String): StudioPick? {
        val name = proposal.text("title")?.trim()?.takeIf { it.length in 1..140 } ?: return null
        val kind = proposal.text("kind")?.takeIf { it in setOf("movie", "tv") } ?: return null
        if ((format == StudioFormat.Movies && kind != "movie") || (format == StudioFormat.Series && kind != "tv")) return null
        val year = proposal.optInt("year").takeIf { it in 1880..2100 } ?: return null
        val match = proposal.optInt("match", -1).takeIf { it in 0..100 } ?: return null
        val title = tmdbLookup { catalog.findStudioTitle(name, kind, year, tmdbKey) } ?: return null
        return StudioPick(title, match, proposal.optString("reason").trim().take(240))
    }

    private fun providerRequest(provider: StudioProvider, credential: String, model: String,
                                endpoint: String, instructions: String, message: String): Request {
        val request = Request.Builder()
        val output = "Return only a JSON object with a name and a picks array. Each pick has title, year, kind (movie or tv), match and reason."
        val payload = when (provider) {
            StudioProvider.Gemini -> {
            request.url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", credential)
            JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "$instructions $output"))))
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", message)))))
                .put("generationConfig", JSONObject().put("responseMimeType", "application/json")
                    .put("responseSchema", outputSchema()).put("maxOutputTokens", 8192))
            }
            StudioProvider.Claude -> {
                request.url(provider.endpoint).header("x-api-key", credential).header("anthropic-version", "2023-06-01")
                JSONObject().put("model", model).put("max_tokens", 4096).put("system", "$instructions $output")
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", message)))
            }
            StudioProvider.Perplexity -> {
                request.url(provider.endpoint).header("Authorization", "Bearer $credential")
                JSONObject().put("model", model).put("instructions", "$instructions $output")
                    .put("input", message).put("max_output_tokens", 4096)
            }
            StudioProvider.Catalog -> error("Select an AI provider.")
            else -> {
                request.url(if (provider == StudioProvider.Custom) studioEndpoint(endpoint) else provider.endpoint)
                if (credential.isNotBlank()) request.header("Authorization", "Bearer $credential")
                JSONObject().put("model", model)
                    .put(if (provider in setOf(StudioProvider.OpenAI, StudioProvider.Groq)) "max_completion_tokens" else "max_tokens", 4096)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", "$instructions $output"))
                        .put(JSONObject().put("role", "user").put("content", message)))
            }
        }
        return request.post(payload.toString().toRequestBody("application/json".toMediaType())).build()
    }

    private suspend fun complete(provider: StudioProvider, credential: String, model: String,
                                 endpoint: String, instructions: String, message: String): JSONObject {
        require(model.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,159}"))) { "Enter a valid model ID." }
        if (provider == StudioProvider.Gemini) require(model.matches(Regex("gemini-[a-z0-9.-]{1,64}"))) { "Enter a valid Gemini model ID." }
        suspend fun generate(id: String) =
            requestJsonWithRetry(providerRequest(provider, credential, id, endpoint, instructions, message), provider)
        val response = try {
            generate(model)
        } catch (failure: StudioHttpError) {
            if (provider != StudioProvider.Gemini || failure.code !in setOf(404, 503) || !model.contains("flash-lite")) throw failure
            val alternate = tmdbLookup { geminiModels(credential) }.orEmpty().sortedDescending()
                .firstOrNull { it != model && it.contains("flash-lite") &&
                    !it.contains("preview") && !it.contains("exp") } ?: throw failure
            generate(alternate)
        }
        val text = when (provider) {
            StudioProvider.Gemini -> response.objects("candidates").firstOrNull()?.optJSONObject("content")
                ?.objects("parts").orEmpty().filterNot { it.optBoolean("thought") }.mapNotNull { it.text("text") }.joinToString("")
            StudioProvider.Claude -> response.objects("content").filter { it.text("type") == "text" }
                .mapNotNull { it.text("text") }.joinToString("")
            StudioProvider.Perplexity -> response.objects("output").filter { it.text("type") == "message" }
                .flatMap { it.objects("content") }.filter { it.text("type") == "output_text" }
                .mapNotNull { it.text("text") }.joinToString("")
            else -> response.objects("choices").firstOrNull()?.optJSONObject("message")?.text("content").orEmpty()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end < start) throw StudioNoRecommendations("No complete recommendations returned. Try fewer titles.")
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrElse {
            throw StudioNoRecommendations("The provider returned an incomplete result. Try fewer titles.")
        }
    }

    private suspend fun geminiModels(credential: String): List<String> {
        val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100")
            .header("x-goog-api-key", credential).build()
        return requestJson(request, StudioProvider.Gemini).objects("models").filter { model ->
            val methods = model.optJSONArray("supportedGenerationMethods")
            methods != null && (0 until methods.length()).any { methods.optString(it) == "generateContent" }
        }.mapNotNull { it.text("name")?.removePrefix("models/") }
            .filter { it.matches(Regex("gemini-[a-z0-9.-]{1,64}")) }
    }

    suspend fun testProvider(provider: StudioProvider, credential: String, model: String, endpoint: String) = requests.withLock {
        val result = completeWithCooldown(provider, credential, model, endpoint,
            "Return a short row named Test with one real movie, its year, kind, match score and short reason.", "Recommend one science fiction film.")
        check(result.objects("picks").isNotEmpty()) { "The provider returned no recommendations." }
    }

    private suspend fun completeWithCooldown(provider: StudioProvider, credential: String, model: String,
                                             endpoint: String, instructions: String, message: String): JSONObject {
        val identity = StudioCooldownKey(provider, if (provider == StudioProvider.Custom) studioEndpoint(endpoint) else "", credential.hashCode())
        cooldowns.check(identity)
        return try {
            complete(provider, credential, model, endpoint, instructions, message).also { cooldowns.succeeded(identity) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: StudioHttpError) {
            cooldowns.failed(identity, failure.code, failure.retryAfter)
            throw failure
        } catch (failure: IOException) {
            cooldowns.failed(identity, 503, null)
            throw failure
        }
    }

    private suspend fun requestJsonWithRetry(request: Request, provider: StudioProvider): JSONObject {
        try { return requestJson(request, provider) }
        catch (failure: StudioHttpError) {
            if (failure.code !in StudioCooldowns.transientErrors || (failure.retryAfter ?: 0) > 10 ||
                failure.code == 429 && failure.retryAfter == null) throw failure
            delay(maxOf((failure.retryAfter ?: 0) * 1000L, 2_000L))
        }
        return requestJson(request, provider)
    }

    private suspend fun requestJson(request: Request, provider: StudioProvider): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("Couldn't reach ${provider.label}. Check your connection and retry."))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { reply ->
                        continuation.resumeWith(runCatching {
                            if (!reply.isSuccessful) throw StudioHttpError(reply.code, studioRetryAfter(reply), when (reply.code) {
                                400 -> "${provider.label} rejected the request. Check the model ID."
                                401, 403 -> "Check your ${provider.label} credentials and model access."
                                402 -> "Your ${provider.label} allowance is unavailable or exhausted."
                                404 -> "That model is unavailable with ${provider.label}."
                                429 -> "${provider.label} reached its request limit. Try again later."
                                else -> "${provider.label} is temporarily unavailable (HTTP ${reply.code})."
                            })
                            JSONObject(reply.peekBody(512_000).string())
                        })
                    }
                }
            })
        }
    private fun outputSchema(): JSONObject {
        val fields = JSONObject().put("title", JSONObject().put("type", "STRING"))
            .put("year", JSONObject().put("type", "INTEGER"))
            .put("kind", JSONObject().put("type", "STRING").put("enum", JSONArray(listOf("movie", "tv"))))
            .put("match", JSONObject().put("type", "INTEGER")).put("reason", JSONObject().put("type", "STRING"))
        val pick = JSONObject().put("type", "OBJECT").put("properties", fields)
            .put("required", JSONArray(listOf("title", "year", "kind", "match", "reason")))
        return JSONObject().put("type", "OBJECT").put("properties", JSONObject()
            .put("name", JSONObject().put("type", "STRING"))
            .put("picks", JSONObject().put("type", "ARRAY").put("items", pick)))
            .put("required", JSONArray(listOf("name", "picks")))
    }
}

internal class StudioHttpError(val code: Int, val retryAfter: Long?, message: String) : IOException(message)
private class StudioNoRecommendations(message: String) : IllegalStateException(message)
