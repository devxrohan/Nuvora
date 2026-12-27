// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.utils

import android.content.Context
import android.util.TypedValue


object UIHelper {
    /** The colour [attribute] (a theme attribute, such as `colorPrimary`) resolves to in this context's theme. */
    fun Context.colorFromAttribute(attribute: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attribute, value, true)
        return value.data
    }
}
