package com.takto.app.library

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.AppThemeSettings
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
                binding.root.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                binding.root.layout(0, 0, px(width), px(height))
                val themeCard = binding.root.findViewById<View>(R.id.appearance_theme_light)
                val backgroundCard = binding.root.findViewById<View>(R.id.background_carbon)
                assertTrue(themeCard.width > 0)
                assertTrue(backgroundCard.width > 0)
                assertTrue(backgroundCard.right <= binding.appearanceContent.width)
                if (width < 600) {
                    assertEquals(LinearLayout.VERTICAL, binding.appearanceContent.orientation)
                    assertEquals(4, binding.appearanceContent.childCount)
                } else {
                    assertEquals(1, binding.appearanceContent.childCount)
                    val columns = binding.appearanceContent.getChildAt(0) as LinearLayout
                    assertEquals(LinearLayout.HORIZONTAL, columns.orientation)
                    assertEquals(2, columns.childCount)
                    assertTrue(columns.getChildAt(0).width > 0)
                    assertTrue(columns.getChildAt(1).width > 0)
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
        val carbon = AppThemeSettings.surfaceColor(context)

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
                    val intensity = panel.root.findViewById<android.widget.SeekBar>(R.id.background_intensity)
                    assertFalse(intensity.isEnabled)
                    panel.root.findViewById<View>(R.id.background_dominant).performClick()
                    assertTrue(intensity.isEnabled)
                    intensity.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                    assertEquals(LibraryAppearance(LibraryBackgroundStyle.DOMINANT_COLOR, 40), preferences.load())
                    activity.findViewById<CassetteFlow>(R.id.flow).onFocusedArtwork("test-focused-cover", cover)
                }

                waitUntil {
                    var tinted = false
                    scenario.onActivity { activity ->
                        val panel = LibraryAppearanceBinding.bind(activity.findViewById(R.id.appearance_settings))
                        val card = panel.root.findViewById<ViewGroup>(R.id.background_dominant)
                        val preview = card.getChildAt(0) as ViewGroup
                        val image = preview.getChildAt(1) as ImageView
                        tinted = (image.drawable as? BitmapDrawable)?.bitmap === cover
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
                    assertEquals(LibraryBackgroundStyle.DOMINANT_COLOR, preferences.load().style)
                    assertEquals(6, panel.root.findViewById<android.widget.SeekBar>(R.id.background_intensity).progress)
                    panel.root.findViewById<View>(R.id.restore_appearance).performClick()
                    assertEquals(LibraryAppearance(), preferences.load())
                    assertFalse(panel.root.findViewById<android.widget.SeekBar>(R.id.background_intensity).isEnabled)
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
