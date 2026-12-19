package com.takto.app.library

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View.MeasureSpec
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CassetteFlowTest {
    @Test fun titleWrappingKeepsCassetteCenterFixed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val portrait = instrumentation.targetContext.createConfigurationContext(
                Configuration().apply { orientation = Configuration.ORIENTATION_PORTRAIT }
            )
            val context = ContextThemeWrapper(portrait, R.style.Theme_Takto)
            val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
            val density = context.resources.displayMetrics.density
            fun center(title: String, lines: Int): Float {
                ui.title.text = title
                val width = (360 * density).toInt()
                val height = (800 * density).toInt()
                ui.root.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                ui.root.layout(0, 0, width, height)
                assertEquals(lines, ui.title.lineCount)
                return ui.flow.top + ui.flow.height / 2f
            }
            val initial = center("Dawn", 1)
            assertEquals(initial, center("A long album title that wraps across two lines", 2), 0f)
            assertEquals(initial, center("Dusk", 1), 0f)
        }
    }

    @Test fun landscapeKeepsLongAlbumTextWithinTheSameCaptionArea() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val landscape = instrumentation.targetContext.createConfigurationContext(
                Configuration().apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
            )
            val context = ContextThemeWrapper(landscape, R.style.Theme_Takto)
            val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
            val density = context.resources.displayMetrics.density
            ui.message.visibility = android.view.View.GONE
            assertTrue(ui.flow.landscape)
            assertEquals(context.getColor(R.color.player_champagne), ui.artist.currentTextColor)
            for ((w, h) in listOf(640 to 320, 886 to 393, 1024 to 768)) {
                val width = (w * density).toInt()
                val height = (h * density).toInt()
                ui.root.setPadding(0, (24 * density).toInt(), (36 * density).toInt(), (16 * density).toInt())
                fun measure(text: String): Int {
                    ui.title.text = text
                    ui.artist.text = text
                    ui.root.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, width, height)
                    assertEquals(1, ui.title.lineCount)
                    assertEquals(1, ui.artist.lineCount)
                    assertTrue(ui.flow.height > 0)
                    assertTrue(ui.info.bottom <= ui.browse.height)
                    assertTrue(ui.flow.right <= width - ui.root.paddingRight)
                    return ui.flow.height
                }
                val initial = measure("Dawn")
                assertEquals(initial, measure("An unusually long album name ".repeat(12)))
                assertTrue(ui.title.layout.getEllipsisCount(0) > 0)
                assertEquals(initial, measure("Dusk"))
            }
        }
    }

    @Test fun fallbackWindowTracksFingerAndRestoresFocusAfterResize() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val albums = List(1000) { Album("$it", "夜行 $it", null, false, emptyList()) }
        instrumentation.runOnMainSync {
            val flow = CassetteFlow(context, null)
            var scrolling = false
            flow.onScrolling = { scrolling = it }
            val loader = LocalArtwork(context)
            val image = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            flow.layout(0, 0, 480, 640)
            flow.setActive(true)
            fun touch(action: Int, x: Float) {
                val now = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(now, now, action, x, 320f, 0)
                flow.onTouchEvent(event)
                event.recycle()
            }
            for (i in listOf(9, 249, 499, 749, 989)) {
                flow.submit(albums, "$i", loader)
                assertFalse(scrolling)
                flow.draw(canvas)
                touch(MotionEvent.ACTION_DOWN, 360f)
                assertTrue(scrolling)
                touch(MotionEvent.ACTION_MOVE, 120f)
                flow.draw(canvas)
                assertEquals(albums[i + 1], flow.selected)
                // A two-line title changes the available height during a drag.
                flow.layout(0, 0, 480, 568)
                touch(MotionEvent.ACTION_MOVE, 360f)
                assertEquals(albums[i], flow.selected)
                flow.setActive(false)
                assertFalse(scrolling)
                flow.layout(0, 0, 360, 480)
                flow.setActive(true)
                assertEquals(albums[i], flow.selected)
                flow.layout(0, 0, 480, 640)
            }
            flow.setActive(false)
        }
    }
}
