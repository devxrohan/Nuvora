package com.devxrohan.nuvora

import kotlin.math.ceil

internal const val PosterAspectRatio = 2f / 3f
internal const val BackdropAspectRatio = 16f / 9f

internal data class ArtworkTarget(val width: Int, val height: Int, val fit: Boolean)

internal fun artworkTarget(width: Int, height: Int, fit: Boolean): ArtworkTarget? {
    if (width <= 0 || height <= 0) return null
    // Share decoded sizes across cards with slightly different layout constraints.
    fun bucket(value: Int): Int = ((value.coerceAtMost(4096) + 63) / 64) * 64
    return ArtworkTarget(bucket(width), bucket(height), fit)
}

internal fun artworkSampleSize(width: Int, height: Int, target: ArtworkTarget?, maxDimension: Int): Int {
    val longest = maxOf(width, height)
    if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
    val requested = if (target == null) maxDimension else {
        val horizontal = target.width.toDouble() / width
        val vertical = target.height.toDouble() / height
        val scale = if (target.fit) minOf(horizontal, vertical) else maxOf(horizontal, vertical)
        ceil(longest * scale.coerceAtMost(1.0)).toInt().coerceIn(1, maxDimension)
    }
    var sample = 1
    while (longest / sample > maxDimension) sample *= 2
    while (longest / (sample * 2L) >= requested) sample *= 2
    return sample
}
