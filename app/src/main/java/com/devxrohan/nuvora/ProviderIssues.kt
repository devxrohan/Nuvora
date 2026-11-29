package com.devxrohan.nuvora

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal enum class ProviderIssue(val message: String) {
    Timeout("The provider took too long to answer."),
    Network("The provider could not be reached."),
    Verification("The provider requires verification."),
    Denied("The provider denied access."),
    RateLimited("The provider is limiting requests. Try again shortly."),
    Unavailable("The provider could not complete this request."),
}

internal class ProviderIssueException(val issue: ProviderIssue) : IOException(issue.message)

private val httpCode = Regex("""(?i)\b(?:HTTP(?:/\d(?:\.\d)?)?|(?:response|status|error)\s+code)\s*[:=]?\s*(401|403|429|5\d\d)\b""")
internal class ProviderHomeException(val displayMessage: String) : IOException(displayMessage)

internal fun providerFailureMessage(error: Exception): String = when (error) {
    is ProviderHomeException -> error.displayMessage
    is SocketTimeoutException -> "The provider connection timed out."
    is UnknownHostException -> "DNS could not resolve the provider's host."
    else -> providerFailureMessage(error.message, error.javaClass.simpleName)
}

private val providerTimeoutMillis = Regex("""(?i)timed out waiting for (\d{1,6}) ms""")
private val exceptionName = Regex("[A-Za-z][A-Za-z0-9]{1,79}")

internal fun providerFailureMessage(message: String?, type: String?): String {
    val error = message.orEmpty().take(300).substringBefore("://")
    val waitMillis = providerTimeoutMillis.find(error)?.groupValues?.get(1)?.toLongOrNull()
    return when {
        verificationMessage.containsMatchIn(error) -> "The provider requires verification. Retry to open its browser."
        waitMillis != null -> "The provider request exceeded its ${waitMillis / 1000}-second timeout."
        httpCode.containsMatchIn(error) -> "The provider returned HTTP ${httpCode.find(error)?.groupValues?.get(1)}."
        type == "JsonDecodingException" || type == "SerializationException" -> "The provider returned data that couldn't be decoded ($type)."
        providerIssue(error) == ProviderIssue.Network -> "DNS could not resolve the provider's host."
        providerIssue(error) == ProviderIssue.Timeout -> "The provider connection timed out."
        type != null && exceptionName.matches(type) -> "The provider failed with $type."
        else -> ProviderIssue.Unavailable.message
    }
}

private val verificationMessage = Regex("""(?i)\b(?:captcha required|challenge required|verification required|verify (?:you are|that you are) human)\b""")

internal fun providerIssue(message: String?): ProviderIssue {
    if (message == null) return ProviderIssue.Unavailable
    // Recognize only explicit failures. In particular, a plain 403 is not proof of a challenge.
    val detail = message.take(500).substringBefore("https://").substringBefore("http://")
    if (verificationMessage.containsMatchIn(detail)) return ProviderIssue.Verification
    return when (httpCode.find(detail)?.groupValues?.get(1)) {
        "401", "403" -> ProviderIssue.Denied
        "429" -> ProviderIssue.RateLimited
        else -> when {
            detail.contains("timed out", ignoreCase = true) || detail.contains("timeout", ignoreCase = true) -> ProviderIssue.Timeout
            detail.contains("unable to resolve host", ignoreCase = true) -> ProviderIssue.Network
            else -> ProviderIssue.Unavailable
        }
    }
}

internal fun providerIssue(error: Exception): ProviderIssue = when (error) {
    is ProviderIssueException -> error.issue
    is SocketTimeoutException -> ProviderIssue.Timeout
    is UnknownHostException -> ProviderIssue.Network
    else -> providerIssue(error.message)
}
