package com.devxrohan.nuvora

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

internal enum class SubtitlePlacement { Bottom, Middle, Top }
internal data class CaptionSpan(val text: String, val italic: Boolean = false, val bold: Boolean = false)
internal data class SubtitleCue(
    val startMs: Long, val endMs: Long, val spans: List<CaptionSpan>,
    val placement: SubtitlePlacement = SubtitlePlacement.Bottom,
)

internal class SubtitleTimeline(cues: List<SubtitleCue>) {
    internal val ordered = cues.sortedBy(SubtitleCue::startMs)
    private val reach = LongArray(ordered.size)
    init {
        var end = 0L
        ordered.forEachIndexed { index, cue ->
            end = maxOf(end, cue.endMs)
            reach[index] = end
        }
    }

    private fun firstStartAfter(positionMs: Long): Int {
        var lower = 0
        var upper = ordered.size
        while (lower < upper) {
            val middle = (lower + upper) ushr 1
            if (ordered[middle].startMs <= positionMs) lower = middle + 1 else upper = middle
        }
        return lower
    }

    fun nextChange(positionMs: Long, visible: List<SubtitleCue>): Long? {
        val nextStart = ordered.getOrNull(firstStartAfter(positionMs))?.startMs
        val nextEnd = visible.minOfOrNull(SubtitleCue::endMs)
        return when {
            nextEnd == null -> nextStart
            nextStart == null -> nextEnd
            else -> minOf(nextStart, nextEnd)
        }
    }

    fun at(positionMs: Long): List<SubtitleCue> {
        val visible = ArrayList<SubtitleCue>()
        for (index in firstStartAfter(positionMs) - 1 downTo 0) {
            if (reach[index] <= positionMs) break
            val cue = ordered[index]
            if (cue.endMs > positionMs) visible.add(cue)
        }
        return visible.asReversed()
    }
}

internal fun decodeSubtitleBytes(bytes: ByteArray, encoding: String): String {
    if (bytes.size >= 2) {
        val mark = (bytes[0].toInt() and 255) * 256 + (bytes[1].toInt() and 255)
        if (mark == 0xFFFE) return bytes.toString(Charsets.UTF_16LE).removePrefix("\uFEFF")
        if (mark == 0xFEFF) return bytes.toString(Charsets.UTF_16BE).removePrefix("\uFEFF")
    }
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        val codePage = encoding.takeIf { it.isNotEmpty() && it in subtitleEncodings } ?: "Windows-1252"
        val charset = runCatching { Charset.forName(codePage) }.getOrElse { Charset.forName("Windows-1252") }
        bytes.toString(charset)
    }
}

private val timePattern = Regex("""^(?:(\d{1,6}):)?(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3})\d*)?$""")
internal fun subtitleTimestamp(text: String): Long? {
    val fields = timePattern.matchEntire(text.trim())?.groupValues ?: return null
    return (fields[1].toLongOrNull() ?: 0) * 3_600_000 + fields[2].toLong() * 60_000 +
        fields[3].toLong() * 1000 + fields[4].padEnd(3, '0').toLong()
}

private val timing = Regex("""^(\S+?)\s*-->\s*(\S+)(.*)$""")
private val assSection = Regex("""(?im)^\s*\[(script info|events|v4\+? styles)\]\s*$""")
private val vttLine = Regex("""(?:^|\s)line:([^,\s]+)""")
private val counter = Regex("""^\d+$""")

internal fun parseSubtitleCues(text: String): List<SubtitleCue> {
    val body = text.removePrefix("\uFEFF")
    if (assSection.containsMatchIn(body)) return parseAssCues(body)
    if ("-->" !in body) return emptyList()
    val lines = body.lineSequence().map(String::trim).toList()
    val result = mutableListOf<SubtitleCue>()
    var index = 0
    while (index < lines.size) {
        val line = lines[index++]
        if (line == "STYLE" || line == "REGION" || line == "NOTE" || line.startsWith("NOTE ")) {
            while (index < lines.size && lines[index].isNotEmpty()) index++
            continue
        }
        val match = timing.matchEntire(line) ?: continue
        val start = subtitleTimestamp(match.groupValues[1]) ?: continue
        val end = subtitleTimestamp(match.groupValues[2]) ?: continue
        val content = StringBuilder()
        while (index < lines.size && lines[index].isNotBlank() && !timing.matches(lines[index])) {
            if (counter.matches(lines[index]) && index + 1 < lines.size && timing.matches(lines[index + 1])) break
            if (content.isNotEmpty()) content.append('\n')
            content.append(lines[index++])
        }
        if (end <= start || content.isBlank()) continue
        val position = vttLine.find(match.groupValues[3])?.groupValues?.get(1).orEmpty()
        val placement = if (position.endsWith('%')) {
            val percent = position.dropLast(1).toDoubleOrNull() ?: 100.0
            when {
                percent < 40 -> SubtitlePlacement.Top
                percent <= 60 -> SubtitlePlacement.Middle
                else -> SubtitlePlacement.Bottom
            }
        } else if ((position.toIntOrNull() ?: -1) >= 0) SubtitlePlacement.Top
        else SubtitlePlacement.Bottom
        val parsed = parseMarkup(content.toString(), false, CaptionStyle(placement = placement), emptyMap())
        if (parsed.first.isNotEmpty()) result += SubtitleCue(start, end, parsed.first, parsed.second)
    }
    return result
}

private data class CaptionStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val placement: SubtitlePlacement = SubtitlePlacement.Bottom,
)

private val defaultAssFields = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
private fun parseAssCues(body: String): List<SubtitleCue> {
    var section = ""
    var events = defaultAssFields
    var styleFields = emptyList<String>()
    val styles = mutableMapOf<String, CaptionStyle>()
    val cues = mutableListOf<SubtitleCue>()
    for (raw in body.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith('[') && line.endsWith(']')) {
            section = line.lowercase()
            continue
        }
        val key = line.substringBefore(':').trim().lowercase()
        val value = line.substringAfter(':', "")
        when (section) {
            "[v4 styles]", "[v4+ styles]" -> when (key) {
                "format" -> styleFields = value.split(',').map { it.trim().lowercase() }
                "style" -> {
                    val fields = styleFields.zip(value.split(',').map(String::trim)).toMap()
                    val name = fields["name"]?.removePrefix("*") ?: continue
                    styles[name] = CaptionStyle(
                        bold = assEnabled(fields["bold"]), italic = assEnabled(fields["italic"]),
                        placement = assPlacement(fields["alignment"]?.toIntOrNull() ?: 2, section == "[v4 styles]"),
                    )
                }
            }
            "[events]" -> when (key) {
                "format" -> events = value.split(',').map { it.trim().lowercase() }
                "dialogue" -> {
                    val fields = events.zip(value.split(',', limit = events.size)).toMap()
                    val start = subtitleTimestamp(fields["start"].orEmpty()) ?: continue
                    val end = subtitleTimestamp(fields["end"].orEmpty()) ?: continue
                    if (end <= start) continue
                    val style = styles[fields["style"]?.trim()?.removePrefix("*")] ?: styles["Default"] ?: CaptionStyle()
                    val parsed = parseMarkup(fields["text"].orEmpty().trim(), true, style, styles)
                    if (parsed.first.isNotEmpty()) cues += SubtitleCue(start, end, parsed.first, parsed.second)
                }
            }
        }
    }
    return cues
}

private fun assEnabled(value: String?): Boolean = value?.toIntOrNull()?.let { it == -1 || it == 1 || it >= 600 } == true
private fun assPlacement(alignment: Int, legacy: Boolean): SubtitlePlacement = when {
    legacy && alignment >= 9 -> SubtitlePlacement.Middle
    legacy && alignment >= 5 -> SubtitlePlacement.Top
    !legacy && alignment >= 7 -> SubtitlePlacement.Top
    !legacy && alignment >= 4 -> SubtitlePlacement.Middle
    else -> SubtitlePlacement.Bottom
}

private val markup = Regex("""\{[^}]*\}|</?[a-zA-Z][^<>]*>|\\[Nnh]|&(?:#[xX][0-9a-fA-F]{1,6}|#\d{1,7}|[a-zA-Z]{2,8});""")
private val assTag = Regex("""\\([^\\]+)""")
private val htmlTag = Regex("""^</?([A-Za-z0-9]+)""")
private val assAlign = Regex("""^an([1-9])$|^a(\d{1,2})$""")
private val assItalic = Regex("""^i([01]?)$""")
private val assBold = Regex("""^b(\d*)$""")
private val assDrawing = Regex("""^p(\d+)$""")
private val entities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"",
    "apos" to "'", "nbsp" to "\u00A0", "lrm" to "\u200E", "rlm" to "\u200F")

private fun parseMarkup(
    text: String, ass: Boolean, style: CaptionStyle, styles: Map<String, CaptionStyle>,
): Pair<List<CaptionSpan>, SubtitlePlacement> {
    val spans = mutableListOf<CaptionSpan>()
    var bold = style.bold
    var italic = style.italic
    var htmlBold = 0
    var htmlItalic = 0
    var drawing = false
    var ruby = false
    var placement: SubtitlePlacement? = null
    fun append(value: String) {
        if (value.isEmpty() || drawing || ruby) return
        val run = CaptionSpan(value, italic || htmlItalic > 0, bold || htmlBold > 0)
        val previous = spans.lastOrNull()
        if (previous != null && previous.italic == run.italic && previous.bold == run.bold) {
            spans[spans.lastIndex] = previous.copy(text = previous.text + value)
        } else spans += run
    }
    var from = 0
    for (token in markup.findAll(text)) {
        append(text.substring(from, token.range.first))
        from = token.range.last + 1
        val value = token.value
        when (value[0]) {
            '{' -> {
                if (!ass && !value.startsWith("{\\")) { append(value); continue }
                for (tag in assTag.findAll(value.dropLast(1))) {
                    val command = tag.groupValues[1].trim()
                    val align = assAlign.matchEntire(command)
                    val italics = assItalic.matchEntire(command)
                    val weight = assBold.matchEntire(command)
                    val paint = assDrawing.matchEntire(command)
                    when {
                        align != null && placement == null -> {
                            val modern = align.groupValues[1].toIntOrNull()
                            placement = assPlacement(modern ?: align.groupValues[2].toInt(), modern == null)
                        }
                        italics != null -> italic = italics.groupValues[1] != "0"
                        weight != null -> bold = weight.groupValues[1].isEmpty() || assEnabled(weight.groupValues[1])
                        paint != null -> drawing = paint.groupValues[1].toIntOrNull() != 0
                        command.startsWith('r') -> {
                            val reset = styles[command.drop(1).trim()] ?: style
                            bold = reset.bold
                            italic = reset.italic
                            drawing = false
                        }
                    }
                }
            }
            '<' -> if (ass) append(value) else {
                val name = htmlTag.find(value)?.groupValues?.get(1)?.lowercase()
                val close = value.startsWith("</")
                when (name) {
                    "i" -> htmlItalic = (htmlItalic + if (close) -1 else 1).coerceAtLeast(0)
                    "b" -> htmlBold = (htmlBold + if (close) -1 else 1).coerceAtLeast(0)
                    "rt" -> ruby = !close
                    "br" -> if (!close) append("\n")
                }
            }
            '\\' -> if (ass || value == "\\N") append(if (value.endsWith('h')) "\u00A0" else "\n") else append(value)
            '&' -> if (ass) append(value) else append(decodeEntity(value))
        }
    }
    append(text.substring(from))
    return spans.takeIf { it.any { span -> span.text.isNotBlank() } }.orEmpty() to (placement ?: style.placement)
}

private fun decodeEntity(value: String): String {
    val body = value.substring(1, value.lastIndex)
    val number = when {
        body.startsWith("#x", ignoreCase = true) -> body.drop(2).toIntOrNull(16)
        body.startsWith('#') -> body.drop(1).toIntOrNull()
        else -> return entities[body] ?: value
    }
    return if (number != null && Character.isValidCodePoint(number) && number !in 0xD800..0xDFFF) {
        String(Character.toChars(number))
    } else value
}
