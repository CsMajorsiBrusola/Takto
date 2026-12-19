package com.takto.app.library

import android.content.res.Configuration
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class LiveSearchLayoutTest {
    @Test fun compactPortrait() = checkBounds(320, 560, false, 0, 0, 250)
    @Test fun compactLandscapeWithCutout() = checkBounds(560, 320, true, 32, 8, 112)
    @Test fun tabletLandscape() = checkBounds(1200, 800, true, 0, 0, 300)

    private fun checkBounds(
        width: Int, height: Int, landscape: Boolean, left: Int, right: Int, keyboard: Int,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val config = Configuration(instrumentation.targetContext.resources.configuration).apply {
                screenWidthDp = width
                screenHeightDp = height
                orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            }
            val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Takto)
            val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
            val density = context.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val widthPx = px(width) + 1
            val exact = View.MeasureSpec.EXACTLY
            fun measure() {
                ui.root.measure(View.MeasureSpec.makeMeasureSpec(widthPx, exact), View.MeasureSpec.makeMeasureSpec(px(height), exact))
                ui.root.layout(0, 0, widthPx, px(height))
            }
            fun bounds(view: View) = Rect(0, 0, view.width, view.height).also { ui.root.offsetDescendantRectToMyCoords(view, it) }
            ui.message.visibility = View.GONE
            ui.footer.attachCaption(ui.info)
            ui.flow.submit(listOf(Album("test", "Album", "Artist", false, emptyList())), "test", LocalArtwork(context))
            ui.root.setPadding(px(left), px(24), px(right), px(24))
            measure()
            val originalFlow = bounds(ui.flow)
            ui.heading.visibility = View.INVISIBLE
            ui.searchBar.visibility = View.VISIBLE
            for (bottom in listOf(24, keyboard, 24)) {
                ui.root.setPadding(px(left), px(24), px(right), px(bottom))
                measure()
                val pill = bounds(ui.root.findViewById(R.id.search_pill))
                val cancel = bounds(ui.cancel)
                val filters = bounds(ui.root.findViewById(R.id.search_filters))
                val flow = bounds(ui.flow)
                val cassette = checkNotNull(ui.flow.focusedCaseBounds())
                val usableCenter = (px(left) + widthPx - px(right)) / 2f
                assertEquals(usableCenter, pill.exactCenterX(), 0f)
                assertEquals(usableCenter, filters.exactCenterX(), 0f)
                assertEquals(usableCenter, flow.left + cassette.centerX(), 0f)
                assertEquals(pill.height(), cancel.height())
                assertEquals(pill.exactCenterY(), cancel.exactCenterY(), 0f)
                assertEquals(widthPx - px(right) - px(if (landscape) 8 else 12), cancel.right)
                assertTrue(pill.width() in 1..px(420) && pill.right <= cancel.left)
                assertTrue(filters.top >= pill.bottom && filters.bottom <= px(height) - px(bottom))
                val filterBounds = listOf(R.id.search_all, R.id.search_songs, R.id.search_albums,
                    R.id.search_artists, R.id.search_playlists).map { bounds(ui.root.findViewById(it)) }
                    .sortedBy { it.left }
                assertTrue(filterBounds.all { it.width() > 0 && filters.contains(it) })
                assertTrue(filterBounds.zipWithNext().all { (first, second) -> first.right <= second.left })
                if (bottom == 24) assertEquals(originalFlow, flow)
            }
        }
    }
}
