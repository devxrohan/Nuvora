package com.devxrohan.nuvora

import java.util.Locale

private val zeroWidth = Regex("[\u200B-\u200F\uFEFF]")
private val symbols = Regex("[\\x{1F300}-\\x{1FAFF}\u2600-\u27BF\u2B00-\u2BFF\uFE0F\u2190-\u21FF]")
private val breaks = Regex("[\r\n\t]+")
private val separators = Regex("""\s*[|•]\s*""")
private val spaces = Regex("""\s+""")
private val repeatedDots = Regex("""(?:\s*·\s*){2,}""")
private val edgeDots = Regex("""^[·\s]+|[·\s]+$""")

internal fun cleanSourceText(value: String?): String =
    value.orEmpty().replace(zeroWidth, "").replace(symbols, " ").replace(breaks, " · ")
        .replace(separators, " · ").replace(spaces, " ").replace(repeatedDots, " · ").replace(edgeDots, "")

internal fun buildSourceDetail(vararg parts: String?): String {
    val accepted = mutableListOf<Pair<String, String>>()
    for (part in parts) {
        val clean = cleanSourceText(part)
        if (clean.isBlank()) continue
        val key = clean.lowercase(Locale.ROOT)
        if (accepted.any { key in it.second }) continue
        accepted.removeAll { it.second in key }
        accepted.add(clean to key)
    }
    return accepted.joinToString(" · ") { it.first }
}
