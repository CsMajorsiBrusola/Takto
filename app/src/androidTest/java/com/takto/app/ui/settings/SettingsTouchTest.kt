package com.takto.app.ui.settings

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.R
import com.takto.app.playback.PlaybackConnection
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class SettingsTouchTest {
    @Test fun rowDragCancelsClickAndTapStillWorksInBothOrientations() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            // All rows fit without footer clearance. Only the reserved footer space
            // should create overflow: this is where native interception regressed.
            for ((width, height) in listOf(390 to 900, 840 to 650)) {
                val config = Configuration(instrumentation.targetContext.resources.configuration).apply {
                    orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                    screenWidthDp = width
                    screenHeightDp = height
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Takto)
                fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
                val page = SettingsPage(context, ScrollView(context), {}, { true }, {}, PlaybackConnection(context), null)
                page.setFooterClearance(dp(900))
                fun layout() {
                    page.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY))
                    page.layout(0, 0, dp(width), dp(height))
                }
                fun descendants(view: View): Sequence<View> = sequence {
                    yield(view)
                    if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
                }
                layout()
                val scroll = descendants(page).filterIsInstance<ScrollView>().first { it.visibility == View.VISIBLE }
                val content = scroll.getChildAt(0)
                assertTrue("Rows must fit without reserved footer space",
                    content.bottom - content.paddingBottom <= scroll.height)
                assertTrue("Native interception must recognize footer overflow", scroll.canScrollVertically(1))
                val row = descendants(scroll).first { it.isClickable }
                val rect = Rect(0, 0, row.width, row.height)
                page.offsetDescendantRectToMyCoords(row, rect)
                val x = rect.centerX().toFloat()
                val y = rect.centerY().toFloat()
                fun gesture(hold: Long, drag: Boolean, cancel: Boolean = false) {
                    val start = SystemClock.uptimeMillis()
                    fun event(action: Int, elapsed: Long, atY: Float) {
                        val event = MotionEvent.obtain(start, start + elapsed, action, x, atY, 0)
                        try { page.dispatchTouchEvent(event) } finally { event.recycle() }
                    }
                    event(MotionEvent.ACTION_DOWN, 0, y)
                    if (drag) {
                        event(MotionEvent.ACTION_MOVE, hold + 30, y - dp(35))
                        event(MotionEvent.ACTION_MOVE, hold + 60, y - dp(85))
                        // Stop before release so a continuing fling cannot consume
                        // the next gesture's DOWN and mask row interception.
                        event(MotionEvent.ACTION_MOVE, hold + 400, y - dp(85))
                    }
                    event(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                        hold + if (drag) 450 else 100, if (drag) y - dp(85) else y)
                }
                repeat(3) { iteration ->
                    scroll.scrollTo(0, 0)
                    gesture(if (iteration == 1) 700 else 0, true)
                    assertTrue("Row drag must scroll at $width x $height", scroll.scrollY > 0)
                    assertFalse("Scroll must release ripple", row.isPressed)
                    assertNull(Bundle().also(page::save).getString("settings.page"))
                }
                scroll.scrollTo(0, 0)
                gesture(0, false, cancel = true)
                assertFalse(row.isPressed)
                assertNull(Bundle().also(page::save).getString("settings.page"))
                gesture(0, false)
                // Unattached views execute native performClick synchronously.
                assertEquals("PLAYBACK", Bundle().also(page::save).getString("settings.page"))
            }
        }
    }
}
