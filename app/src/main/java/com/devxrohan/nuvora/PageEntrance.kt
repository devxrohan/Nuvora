package com.devxrohan.nuvora

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.pageEntrance(route: Any, slideFromSide: Boolean = false, slideBack: Boolean = false): Modifier {
    val entrance = remember(route) { Animatable(0f) }
    val television = usesTelevisionLayout()
    LaunchedEffect(entrance) {
        entrance.animateTo(1f, tween(durationMillis = if (television) 185 else 240, easing = LinearOutSlowInEasing))
    }
    return graphicsLayer {
        val progress = entrance.value
        alpha = progress
        if (slideFromSide || slideBack) {
            translationX = size.width * (1f - progress) * if (slideBack) -.22f else .30f
        } else if (!television) translationY = 8.dp.toPx() * (1f - progress)
    }
}
