package com.devxrohan.nuvora

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import kotlin.math.ceil

internal val networkBufferChoicesMb = listOf(64, 128, 256, 512, 1024)

private const val MIB = 1024L * 1024
private val sizeInLabel = Regex("""(\d+(?:[.,]\d+)?)\s*(gb|mb|gib|mib)\b""", RegexOption.IGNORE_CASE)
private val uhdInLabel = Regex("""\b(4k|uhd|2160[pi]?)\b""")
private val heightInLabel = Regex("""\b(\d{3,4})[pi]\b""")

private val adaptiveRungs = listOf(720, 1080, 1440, 2160)

internal fun deviceAdaptiveHeight(context: Context, panelHeight: Int, hardwareDecoding: Boolean): Int {
    val manager = context.getSystemService(ActivityManager::class.java)
    val totalMb = manager?.memoryInfo()?.totalMem?.div(MIB)
    val low = manager?.isLowRamDevice == true || (totalMb != null && totalMb in 1..2047)
    val deviceCap = when {
        !hardwareDecoding && low -> 720
        hardwareDecoding && totalMb != null && totalMb >= 6144 && !low -> 2160
        else -> 1080
    }
    val panelCap = if (panelHeight > 0) adaptiveRungs.firstOrNull { it >= panelHeight } ?: 2160 else 2160
    return minOf(deviceCap, panelCap)
}

internal fun stepDownAdaptiveHeight(currentCap: Int): Int? =
    adaptiveRungs.lastOrNull { it < currentCap }

internal fun preferredAdaptiveHeight(deviceCap: Int, quality: QualityPreference): Int {
    val height = when (quality) {
        QualityPreference.any -> deviceCap
        QualityPreference.q360 -> 360
        QualityPreference.q480 -> 480
        QualityPreference.q720 -> 720
        QualityPreference.q1080 -> 1080
        QualityPreference.q4k -> 2160
    }
    return minOf(deviceCap, height)
}

private fun ActivityManager.memoryInfo() = ActivityManager.MemoryInfo().also(::getMemoryInfo)

internal const val VLC_DEFAULT_PREFETCH_BYTES = 16L * 1024 * 1024

internal data class PlaybackBufferPlan(
    val mediaOption: String,
    val capacityBytes: Long = VLC_DEFAULT_PREFETCH_BYTES,
)

internal fun networkBufferPlan(
    context: Context,
    stream: StreamResult,
    measuredRuntimeMs: Long?,
    runtimeMinutes: Int?,
    overrideMb: Int?,
    metered: Boolean,
    adaptiveMaxHeight: Int,
): PlaybackBufferPlan? {
    val uri = Uri.parse(stream.url)
    if (uri.scheme?.lowercase() !in listOf("http", "https")) return null

    val memory = context.getSystemService(ActivityManager::class.java)?.memoryInfo()
    val totalMb = memory?.totalMem?.takeIf { it > 0 }?.div(MIB) ?: 4096L
    val freeMb = memory?.availMem?.takeIf { it > 0 }?.div(MIB)
    val ramCapMb = (totalMb / 16).coerceIn(48, 1024)
    val capMb = if (freeMb != null && freeMb < 4 * ramCapMb) ramCapMb / 2 else ramCapMb
    val runtimeMs = measuredRuntimeMs?.takeIf { it > 0 } ?: runtimeMinutes?.toLong()?.times(60_000)
    val kbps = estimateBitrateKbps(stream, runtimeMs)
    val targetSeconds = when {
        metered -> 25
        adaptiveMaxHeight <= 1080 && kbps < 15_000 -> 45
        kbps >= 15_000 -> 90
        else -> 60
    }

    val path = uri.path.orEmpty().lowercase()
    val query = uri.encodedQuery.orEmpty().lowercase()
    return if (looksLikeAdaptiveVideo(path, query)) {
        val topKbps = bitrateForHeight(adaptiveMaxHeight, remux = false)
        val seconds = (overrideMb?.toLong() ?: capMb) * MIB * 8 / (topKbps * 1000L)
        val target = if (overrideMb == null) minOf(seconds, targetSeconds.toLong()) else seconds
        PlaybackBufferPlan(":adaptive-maxbuffer=${target.coerceAtLeast(10) * 1000}")
    } else {
        val wantedMb = ceil(targetSeconds * kbps * 1000.0 / 8 / MIB).toLong()
        val ringMb = overrideMb?.toLong() ?: wantedMb.coerceIn(16, capMb)
        PlaybackBufferPlan(":prefetch-buffer-size=${ringMb * 1024}", capacityBytes = ringMb * MIB)
    }
}

internal fun looksLikeAdaptiveVideo(url: String): Boolean {
    val uri = Uri.parse(url)
    if (uri.scheme?.lowercase() !in listOf("http", "https")) return false
    return looksLikeAdaptiveVideo(uri.path.orEmpty().lowercase(), uri.encodedQuery.orEmpty().lowercase())
}

private fun looksLikeAdaptiveVideo(path: String, query: String): Boolean =
    path.endsWith(".m3u8") || path.endsWith(".m3u") || path.endsWith(".mpd") ||
        ".m3u8" in query || ".mpd" in query

private fun estimateBitrateKbps(stream: StreamResult, runtimeMs: Long?): Int {
    val label = stream.source.lowercase()
    val size = sizeInLabel.find(label)
    if (size != null && runtimeMs != null && runtimeMs >= 1000) {
        val (amount, unit) = size.destructured
        val count = amount.replace(',', '.').toDoubleOrNull()
        if (count != null && count.isFinite() && count > 0) {
            val bytes = count * if (unit.startsWith('g')) MIB * 1024 else MIB
            val kbps = bytes * 8 / (runtimeMs / 1000) / 1000
            if (kbps in 300.0..150_000.0) return kbps.toInt()
        }
    }
    val height = stream.quality?.takeIf { it > 0 } ?: when {
        uhdInLabel.containsMatchIn(label) -> 2160
        else -> heightInLabel.find(label)?.groupValues?.get(1)?.toIntOrNull()
    }
    return height?.let { bitrateForHeight(it, remux = "remux" in label) } ?: 8000
}

private fun bitrateForHeight(height: Int, remux: Boolean): Int = when {
    height >= 2160 -> if (remux) 60_000 else 25_000
    height >= 1080 -> if (remux) 30_000 else 8000
    height >= 720 -> 4000
    else -> 2000
}
