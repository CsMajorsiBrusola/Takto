package com.takto.app.library

import android.content.Context
import androidx.core.content.edit

internal enum class LibraryBackgroundStyle { CARBON, DOMINANT_COLOR, GRADIENT, AMBIENT_GLOW }

internal data class LibraryAppearance(
    val style: LibraryBackgroundStyle = LibraryBackgroundStyle.CARBON,
    val intensity: Int = DEFAULT_INTENSITY,
) {
    companion object {
        const val MIN_INTENSITY = 10
        const val MAX_INTENSITY = 60
        const val INTENSITY_STEP = 5
        const val DEFAULT_INTENSITY = 35

        fun normalizeIntensity(value: Int): Int {
            val bounded = value.coerceIn(MIN_INTENSITY, MAX_INTENSITY)
            return ((bounded + INTENSITY_STEP / 2) / INTENSITY_STEP) * INTENSITY_STEP
        }
    }
}

internal class LibraryAppearancePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("library_appearance", Context.MODE_PRIVATE)

    fun load(): LibraryAppearance {
        val savedStyle = preferences.getString("style", null)
        val style = LibraryBackgroundStyle.entries.firstOrNull { it.name == savedStyle }
            ?: LibraryBackgroundStyle.CARBON
        val intensity = preferences.getInt("intensity", LibraryAppearance.DEFAULT_INTENSITY)
        return LibraryAppearance(style, LibraryAppearance.normalizeIntensity(intensity))
    }

    fun save(appearance: LibraryAppearance) {
        preferences.edit {
            putString("style", appearance.style.name)
            putInt("intensity", LibraryAppearance.normalizeIntensity(appearance.intensity))
        }
    }
}
