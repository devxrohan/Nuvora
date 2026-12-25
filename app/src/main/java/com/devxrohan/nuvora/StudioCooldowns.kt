package com.devxrohan.nuvora

import okhttp3.Response
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal data class StudioCooldownKey(val provider: StudioProvider, val endpoint: String, val credentialHash: Int)

internal class StudioCooldowns(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private data class Failure(val status: Int, val attempts: Int, val until: Long)
    private val failures = LinkedHashMap<StudioCooldownKey, Failure>()

    fun check(key: StudioCooldownKey) {
        val failure = failures[key] ?: return
        val remaining = failure.until - now()
        if (remaining > 0) {
            val seconds = (remaining + 999L) / 1_000L
            throw StudioHttpError(failure.status, seconds, "Try ${key.provider.label} again in $seconds seconds.")
        }
    }

    fun failed(key: StudioCooldownKey, status: Int, retryAfter: Long?) {
        if (status !in transientErrors && status != 402) return
        val previous = failures.remove(key)
        val instant = now()
        val attempts = if (previous != null && instant - previous.until < 30 * 60_000L) {
            (previous.attempts + 1).coerceAtMost(6)
        } else 1
        val initial = when (status) {
            402 -> 300L
            429 -> 60L
            else -> 15L
        }
        val backoff = (initial * (1L shl (attempts - 1))).coerceAtMost(900L)
        val seconds = maxOf(backoff, (retryAfter ?: 0L).coerceIn(0L, 86_400L))
        failures[key] = Failure(status, attempts, instant + seconds * 1000L)
        if (failures.size > 32) failures.remove(failures.keys.first())
    }

    fun succeeded(key: StudioCooldownKey) {
        failures.remove(key)
    }

    companion object {
        val transientErrors = setOf(408, 429, 500, 502, 503, 504, 529)
    }
}

internal fun studioRetryAfter(response: Response): Long? {
    val header = response.header("Retry-After")
    header?.toLongOrNull()?.takeIf { it >= 0L }?.let { return it }
    if (header != null) {
        runCatching {
            (ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() -
                System.currentTimeMillis()).coerceAtLeast(0L) / 1000L
        }.getOrNull()?.let { return it }
    }
    return runCatching {
        val error = JSONObject(response.peekBody(32_000).string()).optJSONObject("error") ?: return@runCatching null
        error.objects("details").firstNotNullOfOrNull { detail ->
            detail.text("retryDelay")?.removeSuffix("s")?.toDoubleOrNull()?.let { kotlin.math.ceil(it).toLong() }
        }
    }.getOrNull()
}
