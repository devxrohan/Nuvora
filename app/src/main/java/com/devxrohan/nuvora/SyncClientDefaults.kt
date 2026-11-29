package com.devxrohan.nuvora

internal object SyncClientDefaults {
    val traktClientId: String get() = BuildConfig.TRAKT_CLIENT_ID
    val simklClientId: String get() = BuildConfig.SIMKL_CLIENT_ID
    val animeSkipClientId: String get() = BuildConfig.ANIMESKIP_CLIENT_ID
}

internal fun savedClientId(configured: String?, fallback: String): String =
    configured?.trim()?.takeIf(String::isNotEmpty) ?: fallback
