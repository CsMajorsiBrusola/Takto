package com.takto.app.library

import android.content.Context
import androidx.core.content.edit

internal data class LocalMusicPreferences(
    val excludedFolders: Set<String> = emptySet(),
    val fastScroll: Boolean = false,
    val ignoreLeadingArticles: Boolean = false,
    val filterNonMusic: Boolean = false,
    val minimumDurationSeconds: Int = 0,
) {
    companion object {
        const val MIN_DURATION_STEP = 15
        val minimumDurationOptions = intArrayOf(0, 15, 30, 45, 60)
    }
}

internal class LocalMusicPreferenceStore(context: Context) {
    private val preferences = context.getSharedPreferences("library_local_music", Context.MODE_PRIVATE)

    fun load() = LocalMusicPreferences(
        excludedFolders = preferences.getStringSet("excluded_folders", emptySet())?.toSet().orEmpty(),
        fastScroll = preferences.getBoolean("fast_scroll", false),
        ignoreLeadingArticles = preferences.getBoolean("ignore_leading_articles", false),
        filterNonMusic = preferences.getBoolean("filter_non_music", false),
        minimumDurationSeconds = preferences.getInt("minimum_duration_seconds", 0)
            .coerceIn(0, 60),
    )

    fun saveFolders(excludedFolders: Set<String>) {
        preferences.edit { putStringSet("excluded_folders", excludedFolders) }
    }

    fun saveFastScroll(enabled: Boolean) {
        preferences.edit { putBoolean("fast_scroll", enabled) }
    }

    fun saveIgnoreLeadingArticles(enabled: Boolean) {
        preferences.edit { putBoolean("ignore_leading_articles", enabled) }
    }

    fun saveFilterNonMusic(enabled: Boolean) {
        preferences.edit { putBoolean("filter_non_music", enabled) }
    }

    fun saveMinimumDuration(seconds: Int) {
        preferences.edit { putInt("minimum_duration_seconds", seconds.coerceIn(0, 60) / 15 * 15) }
    }
}
