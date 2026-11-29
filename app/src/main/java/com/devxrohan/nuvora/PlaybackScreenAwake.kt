package com.devxrohan.nuvora

internal fun keepsScreenOnForPlayback(state: String): Boolean = when (state) {
    "opening", "buffering", "playing" -> true
    else -> false
}
