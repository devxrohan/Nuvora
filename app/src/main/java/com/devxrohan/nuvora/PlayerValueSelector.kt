package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import com.lingjhf.vlc_player.NativePlaybackState

@Composable
internal fun <T> State<NativePlaybackState>.selectPlayerValue(
    vararg keys: Any?,
    select: (NativePlaybackState) -> T,
): State<T> = remember(this, *keys) {
    derivedStateOf(structuralEqualityPolicy()) { select(value) }
}

internal fun NativePlaybackState.chromeSnapshot(): NativePlaybackState =
    copy(position = 0, positionFraction = null, bufferingProgress = null)
