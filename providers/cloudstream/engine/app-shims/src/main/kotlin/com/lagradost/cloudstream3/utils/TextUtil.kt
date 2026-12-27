// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.utils

import android.content.Context


sealed class UiText {
    data class DynamicString(val value: String) : UiText() {
        override fun toString(): String = value
    }

    fun asStringNull(context: Context?): String? = asString(context ?: return null)

    fun asString(context: Context): String = when (this) {
        is DynamicString -> value
    }
}

fun txt(value: String): UiText = UiText.DynamicString(value)

@JvmName("txtNull")
fun txt(value: String?): UiText? = UiText.DynamicString(value ?: return null)
