package com.takto.app.ui.home

import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.R
import com.takto.app.MainActivity
import com.takto.app.TaktoApplication
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.library.IndexedTrackMetadata
import com.takto.app.library.LibraryViewModel
import com.takto.app.library.Track
import com.takto.app.library.TrackMetadataResolver
import com.takto.app.library.db.TrackEntity
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class HomeAddedPreviewTest {
    @Test fun finalAddedRowScrollsAboveTheFooterInBothOrientations() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(390 to 480, 840 to 320)) {
                val configuration = Configuration(instrumentation.targetContext.resources.configuration).apply {
                    orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE
                        else Configuration.ORIENTATION_PORTRAIT
                    screenWidthDp = width
                    screenHeightDp = height
                }
                val context = ContextThemeWrapper(
                    instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_Takto,
                )
                fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()
                val tracks = (1..7).map { index ->
                    Track("content://media/external/audio/media/$index".toUri(),
                        TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Added $index"), null))
                }
                val scope = CoroutineScope(Dispatchers.Main)
                try {
                    val home = HomePage(context, LocalArtwork(context), scope, PlaybackConnection(context),
                        showPlayer = {}, openLibrary = {}, openCollection = {}, playAdded = { _, _ -> },
                        onAddedActions = { _, _ -> }, openAdded = {}, saved = null,
                    )
                    val footerHeight = dp(68)
                    home.setFooterClearance(footerHeight)
                    home.renderCollections(emptyList(), null, tracks.take(5), hasMoreAdded = true)
                    home.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY))
                    home.layout(0, 0, dp(width), dp(height))

                    val scroll = home.descendants().filterIsInstance<ScrollView>().single()
                    val title = scroll.descendants().filterIsInstance<TextView>().single { it.text == "Added 5" }
                    val row = (title.parent as ViewGroup).parent as View
                    assertFalse(scroll.clipToPadding)
                    assertTrue(scroll.canScrollVertically(1))
                    scroll.scrollTo(0, scroll.getChildAt(0).height)
                    val bounds = Rect(0, 0, row.width, row.height)
                    home.offsetDescendantRectToMyCoords(row, bounds)
                    assertTrue(bounds.top >= 0)
                    assertTrue(bounds.bottom <= home.height - footerHeight)
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test fun seeAllOpensTheOrderedTracklistAndBackReturnsToHome() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
            .applicationContext as TaktoApplication
        val previous = application.instrumentationAudioItems
        val fixtures = (1..55).map { index ->
            val title = "Added fixture $index"
            TrackEntity(
                volume = "takto-test", mediaStoreId = index.toLong(),
                contentUri = "content://media/external/audio/media/901$index",
                indexed = IndexedTrackMetadata(title = title, album = "Added fixtures"),
                title = title, album = "Added fixtures", dateAddedSeconds = index.toLong() / 2,
            )
        }
        application.instrumentationAudioItems = fixtures
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { ViewModelProvider(it)[LibraryViewModel::class.java].refresh(true) }
                val deadline = SystemClock.elapsedRealtime() + 5_000
                var opened = false
                while (!opened && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { activity ->
                        val root = activity.findViewById<View>(R.id.library_screen)
                        val seeAll = root.descendants().filterIsInstance<Button>().firstOrNull {
                            it.isShown && it.text == activity.getText(R.string.home_see_all)
                        }
                        if (seeAll != null && root.isLaidOut && !root.isLayoutRequested) {
                            assertHomeScrollReachesFooter(ScreenLibraryBinding.bind(root))
                            opened = seeAll.performClick()
                        }
                    }
                    if (!opened) SystemClock.sleep(32)
                }
                assertTrue("Recently Added should expose See all", opened)
                val detailDeadline = SystemClock.elapsedRealtime() + 5_000
                var detailShown = false
                while (!detailShown && SystemClock.elapsedRealtime() < detailDeadline) {
                    scenario.onActivity { detailShown = it.findViewById<View>(R.id.detail).isShown }
                    if (!detailShown) SystemClock.sleep(32)
                }
                assertTrue("See all should open the loaded tracklist", detailShown)
                scenario.onActivity { activity ->
                    val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                    assertTrue(ui.navHome.isSelected)
                    assertTrue(ui.detail.isShown)
                    assertEquals(activity.getString(R.string.home_recently_added), ui.trackAlbumTitle.text.toString())
                    val shown = (ui.trackList.headerViewsCount until ui.trackList.count).map { index ->
                        (ui.trackList.getItemAtPosition(index) as Track).metadata.title
                    }
                    val newest = fixtures.sortedWith(compareByDescending<TrackEntity> { it.dateAddedSeconds }
                        .thenBy { it.contentUri })
                    assertEquals(newest.take(50).map { it.title }, shown)
                    assertEquals(fixtures.size, ViewModelProvider(activity)[LibraryViewModel::class.java].state.value.tracks.size)
                    ui.trackBack.performClick()
                    assertTrue(ui.navHome.isSelected)
                    assertTrue(ui.root.descendants().filterIsInstance<Button>().any {
                        it.isShown && it.text == activity.getText(R.string.home_see_all)
                    })
                }
            }
        } finally {
            application.instrumentationAudioItems = previous
            runBlocking { application.libraryRepository.refresh(force = true) }
        }
    }

    @Test fun grantedEmptyLibraryShowsTheHomeEmptyState() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
            .applicationContext as TaktoApplication
        val previous = application.instrumentationAudioItems
        application.instrumentationAudioItems = emptyList()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { ViewModelProvider(it)[LibraryViewModel::class.java].refresh(true) }
                val deadline = SystemClock.elapsedRealtime() + 5_000
                var shown = false
                while (!shown && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { activity ->
                        val state = ViewModelProvider(activity)[LibraryViewModel::class.java].state.value
                        val root = activity.findViewById<View>(R.id.library_screen)
                        val empty = root.descendants().filterIsInstance<TextView>().firstOrNull {
                            it.isShown && it.text == activity.getText(R.string.home_added_empty)
                        }
                        if (state.hasPermission && !state.isLoading && empty != null) {
                            assertTrue(state.tracks.isEmpty())
                            assertFalse(root.descendants().filterIsInstance<Button>().any {
                                it.isShown && it.text == activity.getText(R.string.home_see_all)
                            })
                            assertTrue((empty.parent as View).descendants().filterIsInstance<Button>().any {
                                it.isShown && it.text == activity.getText(R.string.home_open_library)
                            })
                            shown = true
                        }
                    }
                    if (!shown) SystemClock.sleep(32)
                }
                assertTrue("Granted empty library should show the Recently Added empty state", shown)
            }
        } finally {
            application.instrumentationAudioItems = previous
            runBlocking { application.libraryRepository.refresh(force = true) }
        }
    }
    private fun assertHomeScrollReachesFooter(ui: ScreenLibraryBinding) {
        val home = ui.root.descendants().filterIsInstance<HomePage>().single { it.isShown }
        val homeSlot = home.parent as View
        val scroll = home.descendants().filterIsInstance<ScrollView>().single()
        for (view in listOf(homeSlot, home, scroll)) {
            val bounds = Rect(0, 0, view.width, view.height)
            ui.root.offsetDescendantRectToMyCoords(view, bounds)
            assertEquals("Home's touch bounds must reach the bottom of the floating footer",
                ui.footer.bottom, bounds.bottom)
        }
        if (!scroll.canScrollVertically(1)) return
        val scrollBounds = Rect(0, 0, scroll.width, scroll.height).also {
            ui.root.offsetDescendantRectToMyCoords(scroll, it)
        }
        val downTime = SystemClock.uptimeMillis()
        val x = scrollBounds.exactCenterX()
        val startY = ui.footer.bottom - ui.footer.paddingBottom / 2f
        val travel = 56 * scroll.resources.displayMetrics.density
        val initialY = scroll.scrollY
        fun dispatch(action: Int, y: Float): Boolean {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            return try {
                ui.root.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        try {
            assertTrue("The Home scroll surface should receive a touch below the pills",
                dispatch(MotionEvent.ACTION_DOWN, startY))
            dispatch(MotionEvent.ACTION_MOVE, startY - travel / 2)
            dispatch(MotionEvent.ACTION_MOVE, startY - travel)
            assertTrue("A drag from the exposed footer gutter should scroll Home", scroll.scrollY > initialY)
        } finally {
            dispatch(MotionEvent.ACTION_CANCEL, startY - travel)
            scroll.scrollTo(0, initialY)
        }
    }

    @Test fun showsFiveTracksVerticallyAndDispatchesActionsAgainstPreviewOrder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val configuration = Configuration(instrumentation.targetContext.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
                screenWidthDp = 390
                screenHeightDp = 840
            }
            val context = ContextThemeWrapper(
                instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_Takto,
            )
            val tracks = (1..7).map { index ->
                Track("content://media/external/audio/media/$index".toUri(),
                    TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Song $index"), null))
            }
            val scope = CoroutineScope(Dispatchers.Main)
            try {
                var played: Pair<List<Track>, Int>? = null
                var overflow: Track? = null
                var opened: List<Track>? = null
                val home = HomePage(context, LocalArtwork(context), scope, PlaybackConnection(context),
                    showPlayer = {}, openLibrary = {}, openCollection = {},
                    playAdded = { queue, index -> played = queue to index },
                    onAddedActions = { _, track -> overflow = track },
                    openAdded = { opened = it }, saved = null,
                )
                home.renderCollections(emptyList(), null, tracks.take(5), hasMoreAdded = true)
                fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()
                home.measure(View.MeasureSpec.makeMeasureSpec(dp(390), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dp(840), View.MeasureSpec.EXACTLY))
                home.layout(0, 0, dp(390), dp(840))

                val views = home.descendants().toList()
                val titles = views.filterIsInstance<TextView>().filter { it.text.startsWith("Song ") }
                assertEquals(tracks.take(5).map { it.metadata.title }, titles.map { it.text.toString() })
                val rows = titles.map { (it.parent as ViewGroup).parent as ViewGroup }
                assertTrue(rows.zipWithNext().all { (before, after) -> before.top < after.top })
                rows[2].performClick()
                assertEquals(tracks.take(5) to 2, played)
                rows[3].descendants().filterIsInstance<ImageButton>().single().performClick()
                assertEquals(tracks[3], overflow)
                views.filterIsInstance<Button>().single { it.text == context.getText(R.string.home_see_all) }
                    .performClick()
                assertEquals(tracks.take(5), opened)
            } finally {
                scope.cancel()
            }
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
