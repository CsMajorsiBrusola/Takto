package com.takto.app.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

internal data class PlaybackPreferences(
    val skipSilence: Boolean = false,
    val fadeDurationSeconds: Int = 0,
    val shuffleReset: Boolean = false,
    val playNextAlbum: Boolean = false,
    val sleepFadeOutSeconds: Int = 5,
)

internal class PlaybackPreferencesStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun load() = PlaybackPreferences(
        skipSilence = preferences.getBoolean(SKIP_SILENCE, false),
        fadeDurationSeconds = preferences.getInt(FADE_DURATION, 0).coerceIn(0, 10),
        shuffleReset = preferences.getBoolean(SHUFFLE_RESET, false),
        playNextAlbum = preferences.getBoolean(PLAY_NEXT_ALBUM, false),
        sleepFadeOutSeconds = preferences.getInt(SLEEP_FADE_OUT, 5).coerceIn(0, 30) / 5 * 5,
    )

    fun save(value: PlaybackPreferences) {
        preferences.edit {
            putBoolean(SKIP_SILENCE, value.skipSilence)
            putInt(FADE_DURATION, value.fadeDurationSeconds.coerceIn(0, 10))
            putBoolean(SHUFFLE_RESET, value.shuffleReset)
            putBoolean(PLAY_NEXT_ALBUM, value.playNextAlbum)
            putInt(SLEEP_FADE_OUT, value.sleepFadeOutSeconds.coerceIn(0, 30) / 5 * 5)
        }
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)

    private companion object {
        const val PREFERENCES = "playback_settings"
        const val SKIP_SILENCE = "skip_silence"
        const val FADE_DURATION = "fade_duration_seconds"
        const val SHUFFLE_RESET = "shuffle_reset"
        const val PLAY_NEXT_ALBUM = "play_next_album"
        const val SLEEP_FADE_OUT = "sleep_fade_out_seconds"
    }
}
