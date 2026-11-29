package com.lagradost.cloudstream3.utils

import androidx.fragment.app.Fragment
import dev.devxrohan.cs3engine.host.HostHooks

object AppContextUtils {
    fun openWebView(fragment: Fragment?, url: String) {
        if (fragment?.isAdded == true) HostHooks.openBrowser(url, Throwable())
    }
}
