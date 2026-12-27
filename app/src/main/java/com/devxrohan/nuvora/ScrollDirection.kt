package com.devxrohan.nuvora

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
internal fun rememberScrollDirection(
    key: Any?, threshold: Dp = 12.dp, onDirection: (forward: Boolean) -> Unit,
): NestedScrollConnection {
    val listener = rememberUpdatedState(onDirection)
    val thresholdPx = with(LocalDensity.current) { threshold.toPx() }
    return remember(key, thresholdPx) {
        object : NestedScrollConnection {
            private var distance = 0f
            private var lastDirection: Boolean? = null

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || consumed.y == 0f ||
                    abs(consumed.x) > abs(consumed.y)) return Offset.Zero
                val forward = consumed.y < 0f
                if (forward == lastDirection) {
                    distance = 0f
                    return Offset.Zero
                }
                if (distance * consumed.y < 0f) distance = 0f
                distance += consumed.y
                if (abs(distance) >= thresholdPx) {
                    lastDirection = forward
                    listener.value(forward)
                    distance = 0f
                }
                return Offset.Zero
            }
        }
    }
}
