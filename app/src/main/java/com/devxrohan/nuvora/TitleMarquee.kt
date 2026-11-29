package com.devxrohan.nuvora

import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun Modifier.titleMarquee(enabled: Boolean): Modifier =
    if (enabled) basicMarquee(iterations = 1, initialDelayMillis = 1_200, velocity = 32.dp)
    else this
