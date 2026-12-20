package com.takto.app.ui.home

import android.content.res.Configuration
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class HomeAddedPreviewTest {
    @Test fun seeAllOpensTheOrderedTracklistAndBackReturnsToHome() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
            .applicationContext as TaktoApplication
        val previous = application.instrumentationAudioItems
        val fixtures = (1..7).map { index ->
            val title = "Added fixture $index"
            TrackEntity(
                volume = "takto-test", mediaStoreId = index.toLong(),
                contentUri = "content://media/external/audio/media/901$index",
                indexed = IndexedTrackMetadata(title = title, album = "Added fixtures"),
                title = title, album = "Added fixtures", dateAddedSeconds = index.toLong(),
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
                        opened = seeAll?.performClick() == true
                    }
                    if (!opened) SystemClock.sleep(32)
                }
                assertTrue("Recently Added should expose See all", opened)
                scenario.onActivity { activity ->
                    val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                    assertTrue(ui.navHome.isSelected)
                    assertTrue(ui.detail.isShown)
                    assertEquals(activity.getString(R.string.home_recently_added), ui.trackAlbumTitle.text.toString())
                    val shown = (ui.trackList.headerViewsCount until ui.trackList.count).map { index ->
                        (ui.trackList.getItemAtPosition(index) as Track).metadata.title
                    }
                    assertEquals(fixtures.asReversed().map { it.title }, shown)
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

    @Test fun showsFiveTracksVerticallyAndDispatchesActionsAgainstFullOrder() {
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
                home.renderCollections(emptyList(), null, tracks)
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
                assertEquals(tracks to 2, played)
                rows[3].descendants().filterIsInstance<ImageButton>().single().performClick()
                assertEquals(tracks[3], overflow)
                views.filterIsInstance<Button>().single { it.text == context.getText(R.string.home_see_all) }
                    .performClick()
                assertEquals(tracks, opened)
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
