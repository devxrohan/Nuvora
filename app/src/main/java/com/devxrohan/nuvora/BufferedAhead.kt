package com.devxrohan.nuvora

import kotlin.math.roundToLong

private const val MAX_BUFFERED_AHEAD_MS = 600_000L
private const val SETTLED_SAMPLES = 2

/** Estimates VLC read-ahead from access and demux counters, discounting bytes discarded by seeks. */
internal class BufferedAheadEstimator {
    private data class Sample(val demuxBytes: Long, val gap: Long, val positionMs: Long, val atMs: Long)
    private var previous: Sample? = null
    private var strandedBytes = 0L
    private var pendingSkipMs: Long? = null
    private var steadyRate: Double? = null
    private var samplesSinceSeek = 0

    fun reset() {
        previous = null
        strandedBytes = 0
        pendingSkipMs = null
        steadyRate = null
        samplesSinceSeek = 0
    }

    fun sample(
        readBytes: Long,
        demuxBytes: Long,
        positionMs: Long,
        atMs: Long,
        seeked: Boolean,
        speed: Float,
        capacityBytes: Long,
    ): Long? {
        val gap = readBytes - demuxBytes
        val prior = previous
        if (prior != null && demuxBytes < prior.demuxBytes) reset()
        previous = Sample(demuxBytes, gap, positionMs, atMs)
        if (prior == null || demuxBytes < prior.demuxBytes) return null

        val interval = atMs - prior.atMs
        if (interval <= 0) return null
        if (seeked) {
            samplesSinceSeek = 0
            val skipped = ((positionMs - prior.positionMs) - interval * speed.toDouble()).roundToLong()
            if (skipped < 0) {
                pendingSkipMs = null
                strandedBytes = minOf(gap, prior.gap).coerceAtLeast(0)
            } else {
                pendingSkipMs = skipped
            }
        } else if (samplesSinceSeek < SETTLED_SAMPLES) {
            samplesSinceSeek++
        }

        val consumed = demuxBytes - prior.demuxBytes
        if (consumed <= 0) return null
        val bytesPerMs = consumed.toDouble() / interval
        if (samplesSinceSeek >= SETTLED_SAMPLES) {
            val steady = steadyRate
            steadyRate = if (steady == null) bytesPerMs else steady + (bytesPerMs - steady) * 0.25
        }
        val rate = steadyRate ?: bytesPerMs

        pendingSkipMs?.let { skipped ->
            strandedBytes = minOf(gap, strandedBytes + (skipped * rate).roundToLong()).coerceAtLeast(0)
            pendingSkipMs = null
        }
        if (gap - strandedBytes > capacityBytes) strandedBytes = gap - capacityBytes

        val aheadMs = ((gap - strandedBytes).coerceAtLeast(0) / rate).roundToLong()
        return aheadMs.takeIf { it <= MAX_BUFFERED_AHEAD_MS }
    }
}

internal fun bufferedFraction(positionMs: Long, durationMs: Long, aheadMs: Long?): Float {
    if (aheadMs == null || durationMs <= 0) return 0f
    return ((positionMs.toDouble() + aheadMs) / durationMs).coerceIn(0.0, 1.0).toFloat()
}
