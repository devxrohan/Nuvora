package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

@Composable
internal fun rememberScrollDirection(key: Any?, onDirection: (forward: Boolean) -> Unit): NestedScrollConnection {
    val listener = rememberUpdatedState(onDirection)
    val threshold = with(LocalDensity.current) { 12.dp.toPx() }
    return remember(key, threshold) {
        object : NestedScrollConnection {
            private var distance = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || consumed.y == 0f) return Offset.Zero
                if (distance * consumed.y < 0f) distance = 0f
                distance += consumed.y
                if (distance <= -threshold || distance >= threshold) {
                    listener.value(distance < 0f)
                    distance = 0f
                }
                return Offset.Zero
            }
        }
    }
}
