package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

internal const val DefaultStudioModel = "gemini-3.5-flash-lite"
internal const val DailyStudioShelf = "daily"
internal const val ForYouStudioShelf = "for-you"

internal enum class StudioFormat(val label: String, val instruction: String) {
    Mixed("Movies & series", "Include both movies and TV series when they fit."),
    Movies("Movies", "Recommend movies only."),
    Series("TV series", "Recommend TV series only.");

    fun accepts(kind: String): Boolean = when (this) {
        Mixed -> kind == "movie" || kind == "tv"
        Movies -> kind == "movie"
        Series -> kind == "tv"
    }
}

internal data class StudioRequest(
    val prompt: String, val format: StudioFormat, val count: Int,
    val mode: StudioMode = StudioMode.Prompt, val genre: StudioGenre? = null,
)

internal data class StudioPick(val title: TmdbTitle, val match: Int?, val reason: String) {
    fun json(): JSONObject = JSONObject().put("title", title.toMediaItem().json()).put("match", match).put("reason", reason)

    companion object {
        fun read(value: JSONObject): StudioPick? {
            val item = value.optJSONObject("title")?.let(MediaItem::from)?.toTmdbTitle() ?: return null
            val match = value.optInt("match", -1).takeIf { it in 0..100 }
            return StudioPick(item, match, value.optString("reason"))
        }
    }
}

internal data class StudioShelf(
    val id: String,
    val name: String,
    val request: StudioRequest,
    val picks: List<StudioPick>,
    val updatedAt: Long,
    val pinned: Boolean,
) {
    val homeKey: String get() = "ai-row:$id"

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name)
        .put("prompt", request.prompt).put("format", request.format.name).put("count", request.count)
        .put("mode", request.mode.name).put("genre", request.genre?.name)
        .put("picks", JSONArray(picks.map(StudioPick::json))).put("updated", updatedAt).put("pinned", pinned)

    companion object {
        fun read(value: JSONObject): StudioShelf? {
            val id = value.text("id") ?: return null
            val name = value.text("name") ?: return null
            val request = StudioRequest(value.optString("prompt"),
                StudioFormat.entries.firstOrNull { it.name == value.optString("format") } ?: StudioFormat.Mixed,
                value.optInt("count", 8).coerceIn(4, 16),
                StudioMode.entries.firstOrNull { it.name == value.optString("mode") } ?: StudioMode.Prompt,
                StudioGenre.entries.firstOrNull { it.name == value.optString("genre") })
            val picks = value.objects("picks").mapNotNull(StudioPick::read)
            if (picks.isEmpty()) return null
            return StudioShelf(id, name, request, picks, value.optLong("updated"), value.optBoolean("pinned"))
        }

        fun draft(name: String, request: StudioRequest, picks: List<StudioPick>) =
            StudioShelf(UUID.randomUUID().toString(), name, request, picks, System.currentTimeMillis(), pinned = true)
    }
}

internal enum class StudioProvider(
    val label: String, val secret: String?, val defaultModel: String,
    val endpoint: String = "", val portal: String = "",
) {
    Catalog("Catalog recommendations", null, ""),
    Gemini("Gemini", "ai_studio_gemini_key", DefaultStudioModel, portal = "https://aistudio.google.com/api-keys"),
    Puter("Puter", "ai_studio_puter_token", "gpt-6-luna", "https://api.puter.com/puterai/openai/v1/chat/completions", "https://puter.com/dashboard"),
    OpenRouter("OpenRouter", "ai_studio_openrouter_key", "openrouter/free", "https://openrouter.ai/api/v1/chat/completions", "https://openrouter.ai/keys"),
    OpenAI("OpenAI", "ai_studio_openai_key", "gpt-6-luna", "https://api.openai.com/v1/chat/completions", "https://platform.openai.com/api-keys"),
    Claude("Claude", "ai_studio_claude_key", "claude-haiku-5-5", "https://api.anthropic.com/v1/messages", "https://console.anthropic.com/settings/keys"),
    Perplexity("Perplexity", "ai_studio_perplexity_key", "openai/gpt-6.2-sol", "https://api.perplexity.ai/v1/agent", "https://www.perplexity.ai/settings/api"),
    XAi("xAI", "ai_studio_xai_key", "grok-4.7", "https://api.x.ai/v1/chat/completions", "https://console.x.ai/"),
    Mistral("Mistral", "ai_studio_mistral_key", "mistral-small-latest", "https://api.mistral.ai/openai/v1/chat/completions", "https://console.mistral.ai/api-keys/"),
    Nvidia("NVIDIA", "ai_studio_nvidia_key", "nvidia/nemotron-3-super-120b-a12b", "https://integrate.api.nvidia.com/v1/chat/completions", "https://build.nvidia.com/"),
    OrcaRouter("OrcaRouter", "ai_studio_orcarouter_key", "openai/gpt-4o-mini", "https://api.orcarouter.ai/v1/chat/completions", "https://www.orcarouter.ai/console"),
    Groq("Groq", "ai_studio_groq_key", "openai/gpt-oss-120b", "https://api.groq.com/openai/v1/chat/completions", "https://console.groq.com/keys"),
    Custom("Custom", "ai_studio_custom_key", ""),
}

internal data class StudioPreferences(
    val provider: StudioProvider,
    val configured: Boolean,
    val model: String,
    val daily: Boolean,
    val personalize: Boolean,
    val endpoint: String = "",
)

internal fun studioEndpoint(value: String): String {
    val raw = value.trim().trimEnd('/')
    val url = raw.toHttpUrlOrNull()
    require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null) { "Enter an HTTPS chat-completions URL." }
    return if (url.encodedPath.endsWith("/chat/completions")) url.toString()
    else raw + "/chat/completions"
}

internal class AiStudioStore(context: Context) {
    private val prefs = context.getSharedPreferences("ai_studio", Context.MODE_PRIVATE)
    private val secrets = TrackerTokenStore(context)
    private val shelfPrefix = "shelf."
    private val storedShelves = MutableStateFlow(readShelves())
    val shelves = storedShelves.asStateFlow()
    private val configuration = MutableStateFlow(readPreferences())
    val settings = configuration.asStateFlow()
    private val lastDraft = MutableStateFlow<StudioShelf?>(null)
    val draft = lastDraft.asStateFlow()

    fun credential(provider: StudioProvider): String? = provider.secret?.let(secrets::read)?.takeIf(String::isNotBlank)
    fun hasCredential(provider: StudioProvider): Boolean = provider == StudioProvider.Catalog ||
        if (provider == StudioProvider.Custom) customEndpoint().isNotBlank() else credential(provider) != null

    fun customEndpoint(): String = prefs.getString("custom_endpoint", "").orEmpty()

    fun modelFor(provider: StudioProvider): String {
        val legacy = prefs.getString("model", "").orEmpty()
        val selected = prefs.getString("provider", null) == provider.name
        return prefs.getString("model.${provider.name}", null)?.takeIf(String::isNotBlank)
            ?: legacy.takeIf { selected && it.isNotBlank() && (provider != StudioProvider.Puter || !it.startsWith("gemini-")) }
            ?: provider.defaultModel
    }

    suspend fun configure(provider: StudioProvider, key: String, clear: Boolean, model: String, daily: Boolean,
                          personalize: Boolean, endpoint: String = "") {
        val chosen = model.trim().ifBlank { provider.defaultModel }
        if (provider != StudioProvider.Catalog) {
            require(chosen.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,159}"))) { "Enter a valid model ID." }
            if (provider == StudioProvider.Gemini) require(chosen.matches(Regex("gemini-[a-z0-9.-]{1,64}"))) { "Enter a valid Gemini model ID." }
        }
        require(key.isBlank() || key.trim().length in 8..4096 && key.trim().none(Char::isWhitespace)) { "Enter a valid API key or token." }
        val custom = if (provider == StudioProvider.Custom) studioEndpoint(endpoint) else ""
        withContext(Dispatchers.IO) {
            if (clear || key.isNotBlank()) provider.secret?.let { secrets.write(it, key.trim().takeUnless { clear }) }
            val editor = prefs.edit().putString("provider", provider.name).putString("model.${provider.name}", chosen)
                .putBoolean("daily", daily).putBoolean("personalize", personalize)
            if (provider == StudioProvider.Custom) editor.putString("custom_endpoint", custom)
            if (key.isNotBlank() || clear || provider != configuration.value.provider || chosen != configuration.value.model ||
                daily != configuration.value.daily || personalize != configuration.value.personalize) editor.remove("daily_attempt").remove("for_you_attempt")
            check(editor.commit()) { "Couldn't save AI settings." }
            configuration.value = readPreferences()
        }
    }

    fun keepDraft(shelf: StudioShelf) { lastDraft.value = shelf }

    @Synchronized
    fun save(shelf: StudioShelf) {
        prefs.edit().putString(shelfPrefix + shelf.id, shelf.json().toString()).apply()
        storedShelves.value = (storedShelves.value.filterNot { it.id == shelf.id } + shelf)
            .sortedByDescending(StudioShelf::updatedAt)
    }

    @Synchronized
    fun delete(id: String) {
        prefs.edit().remove(shelfPrefix + id).apply()
        storedShelves.value = storedShelves.value.filterNot { it.id == id }
    }

    fun beginDailyAttempt(day: String, shelf: String = DailyStudioShelf): Boolean {
        val attempt = if (shelf == DailyStudioShelf) "daily_attempt" else "for_you_attempt"
        if (prefs.getString(attempt, null) == day &&
            System.currentTimeMillis() - prefs.getLong("${attempt}_at", 0L) in 0 until 30 * 60_000L) return false
        prefs.edit().putString(attempt, day).putLong("${attempt}_at", System.currentTimeMillis()).apply()
        return true
    }

    fun cancelDailyAttempt(day: String, shelf: String = DailyStudioShelf) {
        val attempt = if (shelf == DailyStudioShelf) "daily_attempt" else "for_you_attempt"
        if (prefs.getString(attempt, null) == day) prefs.edit().remove(attempt).apply()
    }

    private fun readPreferences(): StudioPreferences {
        val provider = StudioProvider.entries.firstOrNull { it.name == prefs.getString("provider", null) }
            ?: if (hasCredential(StudioProvider.Gemini)) StudioProvider.Gemini else StudioProvider.Catalog
        return StudioPreferences(provider, hasCredential(provider), modelFor(provider),
            prefs.getBoolean("daily", provider == StudioProvider.Catalog), prefs.getBoolean("personalize", provider == StudioProvider.Catalog), customEndpoint())
    }

    private fun readShelves() = prefs.all.mapNotNull { (key, raw) ->
        if (!key.startsWith(shelfPrefix)) return@mapNotNull null
        runCatching { StudioShelf.read(JSONObject(raw as String)) }.getOrNull()
    }.sortedByDescending(StudioShelf::updatedAt)
}
