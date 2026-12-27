package dev.devxrohan.cs3engine.android

import android.content.Context
import android.webkit.WebSettings

@Volatile
private var known: String? = null


internal fun browserAgent(context: Context): String? =
    known ?: runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()?.also { known = it }
