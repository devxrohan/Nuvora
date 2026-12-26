package com.devxrohan.nuvora

internal class DiscoveryLog {
    fun record(provider: String, message: String) {
        if (BuildConfig.DEBUG) android.util.Log.d("NuvoraSources", "$provider · $message")
    }

    fun result(provider: String, streams: List<StreamResult>) {
        val rejected = streams.count { !it.canPlayInApp() }
        record(provider, "Links: " + streams.size + " · Accepted: " + (streams.size - rejected) +
            if (rejected > 0) " · Rejected: $rejected (unsupported encryption)" else "")
    }

    fun failure(provider: String, stage: String, error: Exception) {
        val reason = (error as? ProviderIssueException)?.issue?.message ?: error.javaClass.simpleName
        record(provider, "$stage · $reason")
    }
}
