package com.devxrohan.nuvora

import java.net.ConnectException
import java.net.HttpRetryException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal class CatalogHttpException(val status: Int) : java.io.IOException("Catalog HTTP $status")

internal fun catalogErrorMessage(error: Throwable?, fallback: String): String {
    val status = when (error) {
        is CatalogHttpException -> error.status
        is HttpRetryException -> error.responseCode()
        else -> null
    }
    return when {
        status == 404 || status == 410 -> "This title is unavailable."
        status == 401 || status == 403 -> "The catalog denied access."
        status == 429 -> "Too many requests. Try again shortly."
        status != null && status in 500..599 -> "The catalog is temporarily unavailable."
        error is SocketTimeoutException -> "The catalog took too long to respond."
        error is UnknownHostException || error is NoRouteToHostException || error is ConnectException ->
            "Couldn't connect to the catalog. Check your connection."
        error is SSLException -> "Couldn't establish a secure connection to the catalog."
        else -> fallback
    }
}
