package dev.devxrohan.cs3engine

import okhttp3.Interceptor

object ProviderMetadataCredentials {
    @Volatile private var tmdbKey = ""

    fun configure(key: String) {
        tmdbKey = key.trim()
    }

    internal val interceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val key = tmdbKey
        if (key.isEmpty() || !url.isHttps || url.host != "api.themoviedb.org" || url.port != 443 ||
            "api_key" !in url.queryParameterNames || !url.queryParameter("api_key").isNullOrEmpty()) {
            chain.proceed(request)
        } else {
            val authenticated = url.newBuilder().setQueryParameter("api_key", key).build()
            chain.proceed(request.newBuilder().url(authenticated).build())
        }
    }
}
