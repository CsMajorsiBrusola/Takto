package com.takto.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit

internal enum class AppTheme { LIGHT, DARK, OLED }

internal class AppearanceSettingsPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    var theme: AppTheme
        get() = AppTheme.entries.firstOrNull { it.name == preferences.getString(THEME, null) } ?: AppTheme.DARK
        set(value) { preferences.edit { putString(THEME, value.name) } }

    var keepScreenOn: Boolean
        get() = preferences.getBoolean(KEEP_SCREEN_ON, false)
        set(value) { preferences.edit { putBoolean(KEEP_SCREEN_ON, value) } }

    var showTrackDuration: Boolean
        get() = preferences.getBoolean(TRACK_DURATION, true)
        set(value) { preferences.edit { putBoolean(TRACK_DURATION, value) } }

    var visualEffects: Boolean
        get() = preferences.getBoolean(VISUAL_EFFECTS, true)
        set(value) { preferences.edit { putBoolean(VISUAL_EFFECTS, value) } }

    companion object {
        const val PREFERENCES = "appearance_settings"
        const val THEME = "theme"
        const val KEEP_SCREEN_ON = "keep_screen_on"
        const val TRACK_DURATION = "track_duration"
        const val VISUAL_EFFECTS = "visual_effects"
    }
}

internal object AppThemeSettings {
    fun apply(context: Context) {
        AppCompatDelegate.setDefaultNightMode(
            if (AppearanceSettingsPreferences(context).theme == AppTheme.LIGHT) {
                AppCompatDelegate.MODE_NIGHT_NO
            } else {
                AppCompatDelegate.MODE_NIGHT_YES
            },
        )
    }

    fun isOled(context: Context) = AppearanceSettingsPreferences(context).theme == AppTheme.OLED

    fun surfaceColor(context: Context) =
        if (isOled(context)) Color.BLACK else context.getColor(R.color.takto_portrait_surface)

    fun lightSystemBars(context: Context) =
        AppearanceSettingsPreferences(context).theme == AppTheme.LIGHT
}

internal fun Context.nonessentialAnimationsEnabled(): Boolean {
    if (!AppearanceSettingsPreferences(this).visualEffects) return false
    return if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
    else Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
}
