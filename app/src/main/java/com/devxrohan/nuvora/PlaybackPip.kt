package com.devxrohan.nuvora

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.util.Rational
import android.view.View
import androidx.core.content.ContextCompat
import com.lingjhf.vlc_player.NativePlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

internal class PlaybackPip(private val activity: MainActivity) {
    enum class Command { Rewind, Play, Pause, Forward }

    private val action = "${activity.packageName}.playback.pip"
    private val active = MutableStateFlow(false)
    val inPip = active.asStateFlow()
    val supported = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    private var receiver: BroadcastReceiver? = null

    fun attach(delegate: (Command) -> Unit) {
        if (!supported || receiver != null) return
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != action || !activity.isInPictureInPictureMode) return
                Command.entries.getOrNull(intent.getIntExtra("command", -1))?.let(delegate)
            }
        }
        ContextCompat.registerReceiver(activity, listener, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = listener
    }

    fun detach() {
        receiver?.let(activity::unregisterReceiver)
        receiver = null
    }

    fun modeChanged(enabled: Boolean) { active.value = enabled }

    fun enter(state: NativePlaybackState, view: View): Boolean {
        if (!supported || activity.isFinishing) return false
        return try { activity.enterPictureInPictureMode(parameters(state, view)) }
        catch (_: IllegalStateException) { false }
        catch (_: IllegalArgumentException) { false }
    }

    fun update(state: NativePlaybackState, view: View) {
        if (!activity.isInPictureInPictureMode || activity.isFinishing) return
        try { activity.setPictureInPictureParams(parameters(state, view)) }
        catch (_: IllegalStateException) { }
        catch (_: IllegalArgumentException) { }
    }

    private fun parameters(state: NativePlaybackState, view: View): PictureInPictureParams {
        val playing = state.state == "playing"
        val controls = listOf(
            button(Command.Rewind, R.drawable.ic_replay_10, "Rewind 10 seconds").apply { isEnabled = state.isSeekable },
            if (playing) button(Command.Pause, R.drawable.ic_pause, "Pause")
            else button(Command.Play, R.drawable.ic_play_arrow, "Play"),
            button(Command.Forward, R.drawable.ic_forward_10, "Forward 10 seconds").apply { isEnabled = state.isSeekable },
        )
        val params = PictureInPictureParams.Builder().setActions(controls)
        if (state.videoWidth > 0 && state.videoHeight > 0) {
            val ratio = (state.videoWidth.toDouble() / state.videoHeight).coerceIn(1 / 2.38, 2.38)
            params.setAspectRatio(Rational((ratio * 10_000).roundToInt(), 10_000))
        }
        val bounds = Rect()
        if (!activity.isInPictureInPictureMode && view.getGlobalVisibleRect(bounds)) params.setSourceRectHint(bounds)
        return params.build()
    }

    private fun button(command: Command, icon: Int, title: String): RemoteAction {
        val intent = Intent(action).setPackage(activity.packageName).putExtra("command", command.ordinal)
        val pending = PendingIntent.getBroadcast(activity, command.ordinal, intent, PendingIntent.FLAG_IMMUTABLE)
        return RemoteAction(Icon.createWithResource(activity, icon), title, title, pending)
    }
}
