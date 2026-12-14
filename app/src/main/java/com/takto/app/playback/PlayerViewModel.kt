package com.takto.app.playback

import android.app.Application
import androidx.lifecycle.AndroidViewModel

internal class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    val playback = PlaybackConnection(application)
    val artwork = LocalArtwork(application)

    override fun onCleared() {
        playback.disconnect()
    }
}
