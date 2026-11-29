package com.devxrohan.nuvora

import com.lingjhf.vlc_player.NativePlayerDevice
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

internal data class VolumeSplit(val engine: Int, val system: Double? = null)

internal enum class VolumeRouting(val minimum: Int) {
    SystemThenBoost(0), EngineOnly(0), BoostOnly(100);

    fun split(level: Int): VolumeSplit {
        val clamped = level.coerceAtLeast(minimum)
        if (this != SystemThenBoost) return VolumeSplit(clamped)
        return VolumeSplit(engine = clamped.coerceAtLeast(100), system = clamped.coerceAtMost(100) / 100.0)
    }

    fun join(engine: Int, system: Double?): Int =
        if (this == SystemThenBoost && system != null && engine <= 100) (system * 100).roundToInt()
        else engine.coerceAtLeast(minimum)
}

internal class VolumeDrag(start: Int) {
    private var mayBoost = start >= 100
    private val initial = start
    private var hinted = false

    fun level(offset: Double, maximum: Int): Int {
        val wanted = (initial + offset * 100).roundToInt()
        if (wanted < 100) mayBoost = false
        return wanted.coerceIn(0, if (mayBoost) maximum else 100)
    }

    fun showBoostHint(offset: Double, maximum: Int): Boolean {
        if (hinted || mayBoost || maximum <= 100 || initial + offset * 100 <= 100) return false
        hinted = true
        return true
    }
}

internal class PlaybackVolume(
    private val player: AdaptivePlaybackEngine,
    private val device: NativePlayerDevice,
    private val television: Boolean,
) {
    private var routing: VolumeRouting? = null
    private val writes = Mutex()

    private suspend fun routing(): VolumeRouting {
        if (television && player.usesMedia3) return VolumeRouting.EngineOnly
        return routing ?: when {
            television -> VolumeRouting.BoostOnly
            device.volumeFixed() != false -> VolumeRouting.EngineOnly
            else -> VolumeRouting.SystemThenBoost
        }.also { routing = it }
    }

    suspend fun read(): Int = writes.withLock {
        val route = routing()
        val system = if (route == VolumeRouting.SystemThenBoost) device.volume() else null
        route.join(player.state.value.volume, system)
    }

    suspend fun set(level: Int, maximum: Int): Int = writes.withLock {
        val route = routing()
        val split = route.split(level.coerceIn(route.minimum, maximum))
        val previous = player.state.value.volume
        val applied = if (split.engine == previous) previous else player.setVolume(split.engine)
        val system = split.system?.let { device.setVolume(it) }
        route.join(applied, system ?: split.system)
    }
}
