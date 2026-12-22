package com.takto.app

import android.content.Context
import androidx.core.content.edit

internal class PlayerStyle(context: Context) {
    private val preferences = context.getSharedPreferences("now_playing", Context.MODE_PRIVATE)
    var immersive: Boolean
        get() = preferences.getBoolean("immersive", false)
        set(value) = preferences.edit { putBoolean("immersive", value) }
}
