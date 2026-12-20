package com.takto.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class BottomScrollFadeTest {
    @Test fun blendsOnlyTheBottomStripIntoTheBackdrop() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
            val width = dp(80)
            val height = dp(200)
            val clearance = dp(44)
            val host = FrameLayout(context)
            val content = View(context)
            host.addView(content, FrameLayout.LayoutParams(width, height))
            host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, width, height)
            val fade = BottomScrollFade(host)
            fade.setClearance(clearance)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.BLUE)
                fade.draw(canvas) {
                    canvas.drawColor(Color.RED)
                }
                val x = width / 2
                val above = bitmap.getPixel(x, height - clearance - 1)
                val middle = bitmap.getPixel(x, height - clearance / 2)
                val bottom = bitmap.getPixel(x, height - 1)
                assertEquals(Color.RED, above)
                assertTrue("The middle of the fade should blend content with the backdrop",
                    Color.red(middle) in 1..254 && Color.blue(middle) in 1..254)
                assertTrue("The fade should approach the backdrop at the bottom",
                    Color.blue(bottom) > Color.blue(middle) && Color.red(bottom) < Color.red(middle))

                content.layout(0, 0, width, height - clearance - 1)
                canvas.drawColor(Color.BLUE)
                fade.draw(canvas) {
                    canvas.drawColor(Color.RED)
                }
                assertEquals("Content ending above the strip should skip the fade",
                    Color.RED, bitmap.getPixel(x, height - 1))
            } finally {
                bitmap.recycle()
            }
        }
    }
}
