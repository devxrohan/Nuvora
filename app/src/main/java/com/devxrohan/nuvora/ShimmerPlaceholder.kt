package com.devxrohan.nuvora

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.material3.MaterialTheme

@Composable
internal fun rememberShimmerPhase(animateOnTv: Boolean = true): State<Float> {
    val television = usesTelevisionLayout()
    if (television && !animateOnTv) return remember { mutableFloatStateOf(-2f) }
    val motion = rememberInfiniteTransition(label = "Loading placeholders")
    return motion.animateFloat(
        initialValue = -1f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(durationMillis = if (television) 2_200 else 1_600, easing = LinearEasing)),
        label = "Highlight position",
    )
}

@Composable
internal fun Modifier.shimmerPlaceholder(phase: State<Float>): Modifier {
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlight = MaterialTheme.colorScheme.surfaceContainerHighest
    return drawWithCache {
        val stripe = Size(size.width * .55f, size.height)
        val brush = Brush.linearGradient(
            listOf(base.copy(alpha = 0f), highlight, base.copy(alpha = 0f)),
            end = Offset(stripe.width, stripe.height * .4f),
        )
        onDrawBehind {
            drawRect(base)
            val position = phase.value
            if (position >= -1f) translate(left = size.width * position) { drawRect(brush, size = stripe) }
        }
    }
}
