package dev.devxrohan.cs3engine.android

private val urlText = Regex("""(?:\b[a-z][a-z0-9+.-]*://|\bwww\.)""", RegexOption.IGNORE_CASE)
private val supportRequest = Regex("""\b(?:donate|sponsor us|support (?:us|this (?:app|project)|the developer))\b""",
    RegexOption.IGNORE_CASE)

internal fun extensionNoticeText(raw: String): String? {
    val text = raw.take(480).replace(Regex("""\s+"""), " ").trim()
    if (text.isEmpty() || urlText.containsMatchIn(text) || supportRequest.containsMatchIn(text)) return null
    return text.take(240)
}

internal fun isExtensionLinkAction(action: String?, scheme: String?): Boolean =
    action == "android.intent.action.VIEW" && !scheme.isNullOrBlank() &&
        !scheme.equals("content", true) && !scheme.equals("file", true)
