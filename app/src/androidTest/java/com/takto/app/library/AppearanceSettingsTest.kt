package com.takto.app.library

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.AppTheme
import com.takto.app.AppearanceSettingsPreferences
import com.takto.app.PlayerStyle
import com.takto.app.R
import com.takto.app.databinding.LibraryAppearanceBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test fun selectorsPersistIndependentlyAndDisplaySwitchesUpdateTheirPreferences() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Takto)
            val preferences = AppearanceSettingsPreferences(context)
            val playerStyle = PlayerStyle(context)
            val oldTheme = preferences.theme
            val oldPlayerStyle = playerStyle.immersive
            val oldKeepScreenOn = preferences.keepScreenOn
            val oldTrackDuration = preferences.showTrackDuration
            val oldVisualEffects = preferences.visualEffects
            val backgroundPreferences = LibraryAppearancePreferences(context)
            val oldAppearance = backgroundPreferences.load()
            try {
                val binding = LibraryAppearanceBinding.inflate(LayoutInflater.from(context))
                var selectedBackground: LibraryAppearance? = null
                val panel = LibraryAppearancePanel(binding) {
                    selectedBackground = it
                    backgroundPreferences.save(it)
                }

                assertTrue(binding.root.findViewById<android.view.View>(R.id.appearance_theme_light).performClick())
                assertEquals(AppTheme.LIGHT, preferences.theme)

                assertTrue(binding.root.findViewById<android.view.View>(R.id.appearance_player_immersive).performClick())
                assertTrue(playerStyle.immersive)

                assertTrue(binding.root.findViewById<android.view.View>(R.id.background_gradient).performClick())
                assertEquals(LibraryBackgroundStyle.GRADIENT, selectedBackground?.style)
                assertEquals(LibraryBackgroundStyle.GRADIENT, backgroundPreferences.load().style)

                assertTrue(binding.root.findViewById<android.view.View>(R.id.appearance_keep_screen_on).performClick())
                assertEquals(!oldKeepScreenOn, preferences.keepScreenOn)
                assertTrue(binding.root.findViewById<android.view.View>(R.id.appearance_track_duration).performClick())
                assertEquals(!oldTrackDuration, preferences.showTrackDuration)
                assertTrue(binding.root.findViewById<android.view.View>(R.id.appearance_visual_effects).performClick())
                assertEquals(!oldVisualEffects, preferences.visualEffects)
                assertEquals(AppTheme.LIGHT, preferences.theme)
                assertTrue(playerStyle.immersive)

                panel.render(oldAppearance, null)
            } finally {
                preferences.theme = oldTheme
                preferences.keepScreenOn = oldKeepScreenOn
                preferences.showTrackDuration = oldTrackDuration
                preferences.visualEffects = oldVisualEffects
                playerStyle.immersive = oldPlayerStyle
                backgroundPreferences.save(oldAppearance)
            }
        }
    }
}
