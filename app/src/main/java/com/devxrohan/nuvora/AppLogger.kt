package com.devxrohan.nuvora

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class AppLogEntry(val id: Long, val time: Long, val message: String)

private val httpAddress = Regex("""\bhttps?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
private val authPair = Regex("""\b(?:Bearer|Basic)\s+[^\s,"';}]+""", RegexOption.IGNORE_CASE)
private val cookieHeader = Regex("""\b(?:set-cookie|cookie)\s*:\s*[^\r\n]+""", RegexOption.IGNORE_CASE)
private val secretPair = Regex(
    """\b([\w.-]{0,32}(?:api[_-]?key|token|password|passwd|secret|authorization|signature)[\w.-]{0,32}["']?\s*[:=]\s*)(?:"(?:\\.|[^"\\])*(?:"|$)|'(?:\\.|[^'\\])*(?:'|$)|[^\s,;&}]+)""",
    RegexOption.IGNORE_CASE,
)
private val jwt = Regex("""\beyJ[\w-]{5,}\.[\w-]{5,}\.[\w-]+""")

internal fun redactAppLog(input: String): String =
    input.take(4096)
        .replace(httpAddress, "<URL>")
        .replace(cookieHeader, "<cookie redacted>")
        .replace(authPair, "<redacted>")
        .replace(secretPair) { "${it.groupValues[1]}<redacted>" }
        .replace(jwt, "<redacted>")
        .take(4000)

internal object AppLogger {
    private val entries = MutableStateFlow<List<AppLogEntry>>(emptyList())
    val warnings = entries.asStateFlow()
    private var nextId = 0L

    @Synchronized
    fun warn(message: String, error: Throwable? = null) {
        val suffix = error?.let { ": ${it.javaClass.simpleName}: ${it.message.orEmpty().take(4000)}" }.orEmpty()
        val line = redactAppLog(message.take(4000) + suffix)
        if (line.isBlank()) return
        entries.value = (listOf(AppLogEntry(++nextId, System.currentTimeMillis(), line)) + entries.value).take(300)
        Log.w("Nuvora", line)
    }
}
