package com.takto.app

import com.takto.app.playback.PlaybackState

/** Orientation-specific UI for the playback connection retained by the host. */
internal interface PlayerPresenter {
    /** Apply the latest authoritative state, including command availability. */
    fun render(update: PlaybackState)

    /** Refresh time-dependent UI without overriding a seek preview. */
    fun renderProgress()

    /** Switch between the player and library and cancel hidden UI work. */
    fun setVisible(show: Boolean)

    /** Forward host lifecycle transitions to the presenter. */
    fun setActive(active: Boolean)

    /** Run in a host-owned coroutine that is cancelled when the host stops. */
    suspend fun collectArtwork()

    /** Release view listeners and discard pending UI work before replacing the presenter. */
    fun dispose()
}
