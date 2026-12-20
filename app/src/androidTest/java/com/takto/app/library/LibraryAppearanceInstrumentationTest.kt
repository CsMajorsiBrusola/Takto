package com.takto.app.library

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.databinding.LibraryAppearanceBinding
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class LibraryAppearanceInstrumentationTest {
    @Test fun settingsStackOnCompactScreensAndFitSideBySideOnTablets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(320 to 480, 1024 to 768)) {
                val config = Configuration().apply {
                    screenWidthDp = width
                    screenHeightDp = height
                    orientation = if (width < height) Configuration.ORIENTATION_PORTRAIT
                        else Configuration.ORIENTATION_LANDSCAPE
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config),
                    R.style.Theme_Takto)
                val binding = LibraryAppearanceBinding.inflate(LayoutInflater.from(context))
                LibraryAppearancePanel(binding) {}
                fun px(dp: Int) = (dp * context.resources.displayMetrics.density).roundToInt()
                binding.root.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                binding.root.layout(0, 0, px(width), px(height))
                val preview = binding.previewGroup
                val controls = binding.controlGroup
                assertTrue(binding.previewSurface.width > 0)
                assertTrue(binding.previewSurface.right <= preview.width)
                assertTrue(binding.backgroundStyles.right <= controls.width)
                assertTrue(binding.restoreAppearance.bottom <= controls.height)
                if (width < 600) {
                    assertEquals(LinearLayout.VERTICAL, binding.appearanceContent.orientation)
                    assertTrue(preview.bottom <= controls.top)
                } else {
                    assertEquals(LinearLayout.HORIZONTAL, binding.appearanceContent.orientation)
                    assertTrue(preview.right < controls.left)
                    assertTrue(controls.right <= binding.appearanceContent.width)
                }
            }
        }
    }

    @Test fun surfacesUseDistinctArtworkTreatmentsAndFallBackToCarbon() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backdrop = LibraryBackdrop(context)
        backdrop.setBounds(0, 0, 120, 120)
        backdrop.anchor(35f, 75f)
        val pixels = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(pixels)
        val palette = ArtworkPalette(Color.RED, Color.BLUE, Color.GRAY)
        val carbon = LibraryBackdrop.CARBON_COLOR

        for (style in LibraryBackgroundStyle.entries) {
            backdrop.show(LibraryAppearance(style, 60), null, animate = false)
            backdrop.draw(canvas)
            assertEquals(style.name, carbon, pixels.getPixel(35, 75))
        }
        backdrop.show(LibraryAppearance(), palette, animate = false)
        backdrop.draw(canvas)
        assertEquals(carbon, pixels.getPixel(35, 75))

        backdrop.show(LibraryAppearance(LibraryBackgroundStyle.DOMINANT_COLOR, 10), palette, animate = false)
        backdrop.draw(canvas)
        val subtleRed = Color.red(pixels.getPixel(35, 75))
        backdrop.show(LibraryAppearance(LibraryBackgroundStyle.DOMINANT_COLOR, 60), palette, animate = false)
        backdrop.draw(canvas)
        assertTrue(Color.red(pixels.getPixel(35, 75)) > subtleRed)
        assertEquals(pixels.getPixel(0, 0), pixels.getPixel(119, 119))

        backdrop.show(LibraryAppearance(LibraryBackgroundStyle.GRADIENT, 60), palette, animate = false)
        backdrop.draw(canvas)
        assertTrue(Color.blue(pixels.getPixel(0, 0)) > Color.blue(pixels.getPixel(119, 119)))
        backdrop.show(LibraryAppearance(LibraryBackgroundStyle.AMBIENT_GLOW, 60), palette, animate = false)
        backdrop.draw(canvas)
        assertTrue(Color.blue(pixels.getPixel(35, 75)) > Color.blue(pixels.getPixel(119, 119)))
        pixels.recycle()
    }

    @Test fun settingsUseFocusedArtworkPersistAcrossRotationAndRestoreDefaults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = LibraryAppearancePreferences(context)
        val previous = preferences.load()
        preferences.save(LibraryAppearance())
        val cover = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<View>(R.id.nav_settings).performClick()
                    activity.findViewById<View>(R.id.settings_open_appearance).performClick()
                    val panel = LibraryAppearanceBinding.bind(activity.findViewById(R.id.appearance_settings))
                    assertTrue(panel.root.isShown)
                    assertFalse(panel.backgroundIntensity.isEnabled)
                    panel.root.findViewById<View>(R.id.background_dominant).performClick()
                    assertTrue(panel.backgroundIntensity.isEnabled)
                    val slider = panel.backgroundIntensity
                    slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                    assertEquals(LibraryAppearance(LibraryBackgroundStyle.DOMINANT_COLOR, 40), preferences.load())
                    activity.findViewById<CassetteFlow>(R.id.flow).onFocusedArtwork("test-focused-cover", cover)
                }

                waitUntil {
                    var tinted = false
                    scenario.onActivity { activity ->
                        val panel = LibraryAppearanceBinding.bind(activity.findViewById(R.id.appearance_settings))
                        val surface = panel.previewSurface
                        val background = surface.background as LibraryBackdrop
                        background.finishTransition()
                        if (surface.width > 0 && surface.height > 0) {
                            val image = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
                            background.draw(Canvas(image))
                            val pixel = image.getPixel(surface.width / 2, surface.height / 2)
                            tinted = Color.red(pixel) > Color.green(pixel)
                            image.recycle()
                        }
                    }
                    tinted
                }

                var desiredOrientation = Configuration.ORIENTATION_LANDSCAPE
                scenario.onActivity { activity ->
                    val current = activity.resources.configuration.orientation
                    desiredOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
                        Configuration.ORIENTATION_PORTRAIT
                    } else Configuration.ORIENTATION_LANDSCAPE
                    activity.requestedOrientation = if (desiredOrientation == Configuration.ORIENTATION_LANDSCAPE) {
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                waitUntil {
                    var rotated = false
                    scenario.onActivity { rotated = it.resources.configuration.orientation == desiredOrientation }
                    rotated
                }
                scenario.onActivity { activity ->
                    val panel = LibraryAppearanceBinding.bind(activity.findViewById(R.id.appearance_settings))
                    assertTrue(panel.root.isShown)
                    assertEquals(R.id.background_dominant, panel.backgroundStyles.checkedRadioButtonId)
                    assertEquals(6, panel.backgroundIntensity.progress)
                    panel.restoreAppearance.performClick()
                    assertEquals(LibraryAppearance(), preferences.load())
                    assertEquals(R.id.background_carbon, panel.backgroundStyles.checkedRadioButtonId)
                    assertFalse(panel.backgroundIntensity.isEnabled)
                }
            }
        } finally {
            preferences.save(previous)
            cover.recycle()
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val timeout = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < timeout) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for the library appearance to update")
    }
}
