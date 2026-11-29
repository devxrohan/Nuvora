package com.lingjhf.vlc_player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Android device controls used by the original player surface. */
class NativePlayerDevice(context: Context, useMediaVolumeKeys: Boolean = true) {
    private val activity = context.activity()
    private val brightness = VlcScreenBrightness().apply { activity = this@NativePlayerDevice.activity }
    private val volume = VlcSystemVolume(context)

    init {
        volume.attach(activity)
        volume.setPlayerShown(useMediaVolumeKeys)
    }

    fun brightness(): Double? = brightness.level()
    fun setBrightness(value: Double) = brightness.set(value)

    suspend fun volume(): Double? = read(volume::get) as? Double
    suspend fun setVolume(value: Double): Double? = read { volume.set(value, it) } as? Double
    suspend fun volumeFixed(): Boolean? = read(volume::isFixed) as? Boolean

    fun close() {
        brightness.reset()
        brightness.activity = null
        volume.dispose()
    }

    private suspend fun read(call: (VlcResult) -> Unit): Any? = suspendCancellableCoroutine { result ->
        call(object : VlcResult {
            override fun success(resultValue: Any?) {
                if (result.isActive) result.resume(resultValue)
            }
            override fun error(code: String, message: String?, details: Any?) {
                if (result.isActive) result.resume(null)
            }
        })
    }

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }
}
