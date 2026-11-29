package com.lingjhf.vlc_player

import android.view.Surface

internal interface VlcResult {
    fun success(result: Any?)
    fun error(code: String, message: String?, details: Any?)
}

internal fun interface VlcEventSink {
    fun success(value: Any?)
}

/** Lifecycle of a renderer-owned output surface, used by the original VLC engine. */
internal interface VlcSurfaceProducer {
    val surface: Surface
    fun setSize(width: Int, height: Int)
    fun setCallback(callback: Callback?)
    fun release()

    interface Callback {
        fun onSurfaceAvailable()
        fun onSurfaceCleanup()
    }
}
