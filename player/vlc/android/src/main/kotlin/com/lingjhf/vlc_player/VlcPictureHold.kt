package com.lingjhf.vlc_player

/**
 * Keeps the previous picture visible while the next media opens.
 *
 * libVLC shows a new media's first decoded picture at once, and for a media
 * given a :start-time that is the picture at 0; a hold lasts until libVLC's
 * first time report after the new media's Opening. A media that stops, ends
 * or fails before then leaves it on, and the next arm or release decides.
 * Main thread only: events reach this plugin there.
 */
internal class VlcPictureHold {
    enum class Change { NONE, HOLD, RELEASE }

    private enum class Phase { OFF, AWAITING_OPENING, AWAITING_TIME }

    private var phase = Phase.OFF

    val held: Boolean get() = phase != Phase.OFF

    fun arm(keepPicture: Boolean, hasPicture: Boolean): Change {
        if (!keepPicture) {
            val wasHeld = held
            phase = Phase.OFF
            return if (wasHeld) Change.RELEASE else Change.NONE
        }
        if (held) {
            phase = Phase.AWAITING_OPENING
            return Change.NONE
        }
        if (!hasPicture) return Change.NONE
        phase = Phase.AWAITING_OPENING
        return Change.HOLD
    }

    fun onOpening() {
        if (phase == Phase.AWAITING_OPENING) phase = Phase.AWAITING_TIME
    }

    fun onTimeChanged(): Change = endIfOpened()

    /// Retain the held frame until the next media opens or the player releases it.
    fun onMediaGone(): Change = Change.NONE

    fun release(): Change {
        val wasHeld = held
        phase = Phase.OFF
        return if (wasHeld) Change.RELEASE else Change.NONE
    }

    private fun endIfOpened(): Change {
        if (phase != Phase.AWAITING_TIME) return Change.NONE
        phase = Phase.OFF
        return Change.RELEASE
    }
}
