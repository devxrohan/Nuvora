// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.network

import dev.devxrohan.cs3engine.host.ClearanceInterceptor
import dev.devxrohan.cs3engine.host.WebClearanceStore
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response
import java.net.URI


class CloudflareKiller : Interceptor {
    companion object {
        fun parseCookieMap(cookie: String): Map<String, String> = cookie.split(";").associate {
            val split = it.split("=")
            (split.getOrNull(0)?.trim() ?: "") to (split.getOrNull(1)?.trim() ?: "")
        }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
    }

    /** Clearance cookies per host, shared by every instance. */
    val savedCookies: MutableMap<String, Map<String, String>> get() = WebClearanceStore.cookies

    /** Headers that pass [url]'s challenge (cookies and User-Agent), for plugins' own requests. */
    fun getCookieHeaders(url: String): Headers = WebClearanceStore.headers(URI(url).host)

    override fun intercept(chain: Interceptor.Chain): Response = ClearanceInterceptor.interceptForKiller(chain)
}
