package com.devxrohan.nuvora

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val entryCurve = CubicBezierEasing(.175f, .885f, .32f, 1.275f)

@Composable
internal fun Modifier.searchEntry(index: Int): Modifier {
    // Lazy rows may recompose later cards while scrolling. Only stage the initial group.
    if (usesTelevisionLayout() || index >= 5) return this
    val motion = remember { Animatable(0f) }
    val opacity = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index * 28L)
        launch { motion.animateTo(1f, tween(440, easing = entryCurve)) }
        opacity.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        alpha = opacity.value
        translationY = 20.dp.toPx() * (1f - motion.value)
        scaleX = .92f + .08f * motion.value
        scaleY = scaleX
    }
}

@Composable
internal fun Modifier.searchLabelStamp(): Modifier {
    if (usesTelevisionLayout()) return this
    val scale = remember { Animatable(1.12f) }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    return graphicsLayer {
        transformOrigin = TransformOrigin(0f, .5f)
        scaleX = scale.value
        scaleY = scale.value
    }
}
