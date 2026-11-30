package dev.devxrohan.cs3engine.android

private val whitespace = Regex("""\s+""")
private val urlText = Regex("""(?:\b[a-z][a-z0-9+.-]*://|\bwww\.)""", RegexOption.IGNORE_CASE)
private val supportRequest = Regex("""\b(?:donate|sponsor us|support (?:us|this (?:app|project)|the developer))\b""",
    RegexOption.IGNORE_CASE)
private val popupSupportRequest = Regex(
    """\b(?:support (?:us|me|this (?:app|extension|project)|the (?:developer|creator|project))|(?:make|consider making) a donation|buy (?:us|me) a coffee|sponsor (?:us|the (?:developer|project))|watch an ad to support)\b""",
    RegexOption.IGNORE_CASE,
)
private val repositorySupportTitle = Regex(
    """^[\p{P}\p{S}\s]*support\s+[^\r\n]{1,64}\s+(?:repo(?:sitory)?|extensions?)[\p{P}\p{S}\s]*$""",
    RegexOption.IGNORE_CASE,
)
private val supportLabel = Regex(
    """^(?:support|developer support|donat(?:e(?: now)?|ion|ions)|buy me a coffee)[\s!.…]*$""",
    RegexOption.IGNORE_CASE,
)

internal fun isExtensionSupportPopup(words: List<String>): Boolean =
    words.firstOrNull()?.trim()?.let { supportLabel.matches(it) || repositorySupportTitle.matches(it) } == true ||
        words.any { popupSupportRequest.containsMatchIn(it.replace(whitespace, " ").trim()) }

internal fun extensionNoticeText(raw: String): String? {
    val text = raw.take(480).replace(whitespace, " ").trim()
    if (text.isEmpty() || urlText.containsMatchIn(text) || supportRequest.containsMatchIn(text)) return null
    return text.take(240)
}

internal fun isExtensionLinkAction(action: String?, scheme: String?): Boolean =
    action == "android.intent.action.VIEW" && !scheme.isNullOrBlank() &&
        !scheme.equals("content", true) && !scheme.equals("file", true)
