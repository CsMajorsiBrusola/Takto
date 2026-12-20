package com.takto.app

import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.ListView
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.ui.MetadataTextView
import com.takto.app.library.Album
import com.takto.app.library.CollectionPresenter
import com.takto.app.library.GlobalSearchPage
import com.takto.app.library.IndexedTrackMetadata
import com.takto.app.library.LibraryBrowseList
import com.takto.app.library.LibraryViewModel
import com.takto.app.library.SearchGroups
import com.takto.app.library.Track
import com.takto.app.library.TrackMetadataResolver
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.ui.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class NavigationTest {
    @Test fun searchResultsScrollBehindFooterAndClearTheLargerOfFooterOrKeyboard() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                for ((width, height) in listOf(390 to 700, 840 to 320)) {
                    val configuration = Configuration(activity.resources.configuration).apply {
                        orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE
                            else Configuration.ORIENTATION_PORTRAIT
                        screenWidthDp = width
                        screenHeightDp = height
                    }
                    val context = ContextThemeWrapper(
                        activity.createConfigurationContext(configuration), R.style.Theme_Takto,
                    )
                    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
                    val scope = CoroutineScope(Dispatchers.Main)
                    val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
                    val presenter = CollectionPresenter(
                        ui, ViewModelProvider(activity)[LibraryViewModel::class.java],
                        PlaybackConnection(context), LocalArtwork(context), scope,
                        WindowCompat.getInsetsController(activity.window, activity.window.decorView),
                        refresh = {}, showPlayer = {}, onBrowseSearchVisibilityChanged = {}, saved = null,
                    )
                    try {
                        val host = ui.root
                        val footer = ui.footer
                        fun measure() {
                            host.measure(MeasureSpec.makeMeasureSpec(dp(width), MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(dp(height), MeasureSpec.EXACTLY))
                            host.layout(0, 0, dp(width), dp(height))
                        }
                        footer.showTrack(true)
                        measure()
                        val homeFooter = Rect(footer.left, footer.top, footer.right, footer.bottom)
                        ui.navSearch.performClick()
                        val page = host.findViewById<GlobalSearchPage>(R.id.global_search)
                        val albums = List(24) { Album("search-$it", "Album $it", "Artist", false, emptyList()) }
                        val songs = List(24) { index ->
                            Track("content://media/external/audio/media/$index".toUri(),
                                TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Song $index"), null))
                        }
                        page.display(SearchGroups(albums, emptyList(), emptyList(), songs))
                        val resultLists = listOf(R.id.global_collections, R.id.global_songs)
                            .map { page.findViewById<ListView>(it) }
                            .filter { it.visibility == View.VISIBLE }
                        assertEquals(if (width > height) 2 else 1, resultLists.size)
                        for (keyboard in listOf(0, 30, 120)) {
                            presenter.onImeInsets(dp(keyboard))
                            measure()
                            assertEquals(homeFooter, Rect(footer.left, footer.top, footer.right, footer.bottom))
                            assertEquals(footer.bottom, page.bottom)
                            val clearance = maxOf(footer.height, dp(keyboard))
                            for (results in resultLists) {
                                assertFalse(results.clipToPadding)
                                assertEquals(clearance + dp(12), results.paddingBottom)
                                repeat(120) { results.scrollListBy(dp(45)) }
                                assertEquals(results.count - 1, results.lastVisiblePosition)
                                val last = results.getChildAt(results.childCount - 1)
                                val bounds = Rect(0, 0, last.width, last.height)
                                host.offsetDescendantRectToMyCoords(last, bounds)
                                assertTrue(bounds.bottom <= footer.bottom - clearance)
                            }
                        }
                    } finally {
                        presenter.dispose()
                        scope.cancel()
                    }
                }
            }
        }
    }

    @Test fun landscapeHomeSettingsAndSearchShareExpandedMiniPlayerGeometry() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val configuration = Configuration(activity.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 840
                    screenHeightDp = 320
                }
                val context = ContextThemeWrapper(activity.createConfigurationContext(configuration), R.style.Theme_Takto)
                val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val presenter = CollectionPresenter(
                    ui, ViewModelProvider(activity)[LibraryViewModel::class.java],
                    PlaybackConnection(context), LocalArtwork(context), scope,
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView),
                    refresh = {}, showPlayer = {}, onBrowseSearchVisibilityChanged = {}, saved = null,
                )
                try {
                    val density = context.resources.displayMetrics.density
                    fun dp(value: Int) = (value * density).roundToInt()
                    fun measure() {
                        val width = dp(840)
                        val height = dp(320)
                        ui.root.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                        ui.root.layout(0, 0, width, height)
                    }
                    fun bounds(view: View) = Rect(view.left, view.top, view.right, view.bottom)

                    ui.footer.showTrack(true)
                    assertTrue(ui.navHome.isSelected)
                    measure()
                    val expandedMini = bounds(ui.mini)
                    val navigation = bounds(ui.navigation)
                    assertEquals(dp(56), expandedMini.height())
                    assertEquals(dp(56), navigation.height())
                    assertEquals(dp(268), navigation.width())
                    assertTrue(expandedMini.width() > navigation.width())
                    assertEquals(0, ui.info.width)
                    for (destination in listOf(ui.navSettings, ui.navSearch)) {
                        destination.performClick()
                        assertTrue(destination.isSelected)
                        measure()
                        assertEquals(expandedMini, bounds(ui.mini))
                        assertEquals(navigation, bounds(ui.navigation))
                        assertEquals(0, ui.info.width)
                    }
                    ui.navLibrary.performClick()
                    measure()
                    assertEquals(navigation, bounds(ui.navigation))
                    assertEquals(ui.navigation.width, ui.mini.width)
                    assertTrue(ui.info.width > 0)
                } finally {
                    presenter.dispose()
                    scope.cancel()
                }
            }
        }
    }

    @Test fun landscapeSettingsLaysOutBothColumnsOnFirstPass() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val configuration = Configuration(instrumentation.targetContext.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
                screenWidthDp = 840
                screenHeightDp = 320
            }
            val context = ContextThemeWrapper(
                instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_Takto,
            )
            val page = SettingsPage(context, ScrollView(context), {}, { true }, {},
                PlaybackConnection(context), null)
            val density = context.resources.displayMetrics.density
            val width = (840 * density).roundToInt()
            val height = (320 * density).roundToInt()
            page.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            page.layout(0, 0, width, height)

            fun labelBounds(resource: Int): Rect {
                val text = context.getString(resource)
                val matches = ArrayList<View>()
                page.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
                val label = matches.filterIsInstance<TextView>().single { it.text.toString() == text }
                assertTrue("Settings label must be laid out during the first pass", label.width > 0 && label.height > 0)
                return Rect(0, 0, label.width, label.height).also { page.offsetDescendantRectToMyCoords(label, it) }
            }
            val music = labelBounds(R.string.settings_music)
            val system = labelBounds(R.string.settings_system)
            assertEquals(music.top, system.top)
            assertTrue(music.left < system.left)
            assertTrue(labelBounds(R.string.personalization_name).top < height)
        }
    }

    @Test fun categorySelectionSurvivesNavigationAndRecreation() {
        fun selectedPlaylist(ui: ScreenLibraryBinding): String? {
            val list = (0 until ui.coverGroup.childCount)
                .map(ui.coverGroup::getChildAt)
                .filterIsInstance<LibraryBrowseList>()
                .firstOrNull { it.isShown }
            val album = if (list == null) ui.flow.selected else {
                val key = list.focusedKey
                (0 until list.count).asSequence()
                    .map { list.getItemAtPosition(it) as Album }
                    .firstOrNull { it.key == key }
            }
            return album?.takeIf { it.isPlaylist || it.creation }?.key
        }

        fun awaitSelectedPlaylist(scenario: ActivityScenario<MainActivity>): String {
            var selected: String? = null
            val deadline = SystemClock.elapsedRealtime() + 12_000
            while (selected == null && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity { activity ->
                    selected = selectedPlaylist(ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen)))
                }
                if (selected == null) SystemClock.sleep(40)
            }
            return checkNotNull(selected) { "No selected playlist in the active library view" }
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.navLibrary.performClick()
                assertTrue(ui.categoryAll.isSelected)
                ui.categoryAlbums.performClick()
                assertTrue(ui.categoryAlbums.isSelected)
                ui.categoryPlaylists.performClick()
                assertTrue(ui.categoryPlaylists.isSelected)
            }
            val selected = awaitSelectedPlaylist(scenario)
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.navSettings.performClick()
                ui.navLibrary.performClick()
                assertTrue(ui.categoryPlaylists.isSelected)
            }
            scenario.recreate()
            assertEquals(selected, awaitSelectedPlaylist(scenario))
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                assertTrue(ui.categoryPlaylists.isSelected)
                if (ui.flow.isShown) assertEquals(ui.flow.selected?.title, ui.title.text.toString())
            }
        }
    }

    @Test fun categorySlideAndSortToggleRemainIndependent() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var original: String
            lateinit var start: Rect
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.nav_library).performClick()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                original = ui.sortToggle.contentDescription.toString()
                start = Rect(ui.sortToggle.left, ui.sortToggle.top, ui.sortToggle.right, ui.sortToggle.bottom)
                ui.categorySinger.performClick()
                ui.sortToggle.performClick()
                assertNotEquals(original, ui.sortToggle.contentDescription)
                assertTrue(ui.categorySinger.isSelected)
            }
            SystemClock.sleep(70)
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.categoryAlbums.performClick()
                ui.categoryPlaylists.performClick()
                ui.categorySinger.performClick()
                ui.sortToggle.performClick()
                assertEquals(original, ui.sortToggle.contentDescription)
            }
            SystemClock.sleep(500)
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                assertEquals(3f, ui.categoryPill.indicatorPosition, .001f)
                assertEquals(activity.getColor(R.color.player_champagne), ui.categorySinger.currentTextColor)
                assertEquals(activity.getColor(R.color.takto_portrait_primary), ui.categoryAll.currentTextColor)
                assertEquals(start, Rect(ui.sortToggle.left, ui.sortToggle.top, ui.sortToggle.right, ui.sortToggle.bottom))
                assertTrue(ui.categorySinger.isSelected)
            }
        }
    }

    @Test fun pillsShareBoundsAndReserveTheFooter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val sizes = listOf(
                Triple(260, 480, 0), Triple(320, 560, 0), Triple(393, 886, 0), Triple(800, 1024, -16),
                Triple(640, 320, 36), Triple(640, 320, -36),
                Triple(886, 393, 36), Triple(1024, 768, -36),
            )
            for ((w, h, inset) in sizes) {
                val config = Configuration().apply {
                    orientation = if (w > h) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Takto)
                val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
                val density = context.resources.displayMetrics.density
                fun dp(value: Int) = (value * density).roundToInt()
                ui.footer.attachCaption(ui.info)
                ui.footer.showTrack(true)
                ui.message.visibility = View.GONE
                ui.title.text = "Long album title ".repeat(12)
                ui.artist.text = "Long album artist ".repeat(12)
                ui.miniTitle.text = "A track ".repeat(20)
                val insetLeft = dp(inset.coerceAtLeast(0))
                val insetRight = dp((-inset).coerceAtLeast(0))
                val width = dp(w) + if (w > h && (dp(w) - insetLeft - insetRight) % 2 == 0) 1 else 0
                ui.root.setPadding(insetLeft, dp(24), insetRight, dp(24))
                fun measure() {
                    ui.root.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(dp(h), MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, width, dp(h))
                }
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    ui.root.offsetDescendantRectToMyCoords(view, it)
                }
                measure()
                val pill = bounds(ui.categoryControls)
                val category = bounds(ui.categoryWindow)
                val sort = bounds(ui.sortToggle)
                assertEquals(dp(48), category.height())
                assertEquals(category.height(), sort.height())
                assertEquals(category.top, sort.top)
                assertEquals(dp(8), sort.left - category.right)
                assertEquals(dp(48), sort.width())
                assertTrue(abs(pill.left + pill.right - insetLeft - (width - insetRight)) <= 1)
                if (w < h) {
                    assertEquals(bounds(ui.navigation).left, category.left)
                    assertEquals(bounds(ui.navigation).right, sort.right)
                    assertTrue(category.top - bounds(ui.headingControls).bottom in dp(12)..dp(16))
                }
                assertTrue(sort.bottom <= bounds(ui.flow).top)
                assertTrue(ui.categoryPill.width >= category.width())
                if (w > h || (w >= 393 && context.resources.configuration.fontScale <= 1f)) {
                    assertEquals(category.width(), ui.categoryPill.width)
                }
                if (ui.categoryPill.width > category.width()) {
                    assertTrue(ui.categoryWindow.canScrollHorizontally(1))
                    ui.categoryWindow.scrollTo(ui.categoryPill.width, 0)
                    assertTrue(bounds(ui.categorySinger).right <= category.right)
                    assertTrue(bounds(ui.categorySinger).left >= category.left)
                    ui.categoryWindow.scrollTo(0, 0)
                }
                assertFalse(Rect.intersects(pill, bounds(ui.headingControls)))
                assertFalse(Rect.intersects(pill, bounds(ui.headingTitle)))
                for (button in listOf(ui.categoryAll, ui.categoryAlbums, ui.categoryPlaylists,
                    ui.categorySinger)) {
                    assertTrue("${button.text} at ${w}dp: ${bounds(button)}", button.width >= dp(48) && button.height >= dp(48))
                    assertTrue(button.paint.measureText(button.text.toString()) <= button.width)
                    assertTrue(abs(button.width - ui.categoryAll.width) <= 1)
                    assertEquals(0, button.layout.getEllipsisCount(0))
                }
                assertEquals(ui.mini.width, ui.navigation.width)
                assertEquals(dp(56), ui.mini.height)
                assertEquals(dp(56), ui.navigation.height)
                if (w > h) {
                    assertTrue(ui.navigation.width <= dp(268))
                    assertSame(ui.footer, ui.info.parent)
                    assertTrue(ui.info.width > 0)
                    assertTrue(ui.mini.right < ui.info.left)
                    assertTrue(ui.info.right < ui.navigation.left)
                    for (label in listOf(ui.title, ui.artist)) {
                        assertTrue(ui.openAlbum.left + label.left >= 0)
                        assertTrue(ui.openAlbum.left + label.right <= ui.info.width)
                    }
                    assertEquals(ui.mini.bottom, ui.navigation.bottom)
                    val usable = Rect(insetLeft, ui.root.paddingTop, width - insetRight, dp(h) - ui.root.paddingBottom)
                    val heading = bounds(ui.heading)
                    val headingTitle = bounds(ui.headingTitle)
                    val categories = bounds(ui.categoryControls)
                    val controls = bounds(ui.headingControls)
                    val flow = bounds(ui.flow)
                    val footer = bounds(ui.footer)
                    val mini = bounds(ui.mini)
                    val caption = bounds(ui.info)
                    val navigation = bounds(ui.navigation)
                    val dimensions = "${w}x${h}dp, usable $usable"
                    assertEquals(dimensions, 1, usable.width() % 2)
                    assertEquals(dimensions, mini.left, headingTitle.left)
                    assertEquals(dimensions, navigation.right, controls.right)
                    assertEquals(dimensions, mini.left - usable.left, usable.right - navigation.right)
                    for (centered in listOf(categories, flow, caption, bounds(ui.title), bounds(ui.artist))) {
                        assertEquals("$dimensions: $centered is off-center",
                            usable.left + usable.right, centered.left + centered.right)
                    }
                    val centerline = mini.top + mini.bottom
                    assertTrue(abs(centerline - caption.top - caption.bottom) <= 1)
                    assertEquals(centerline, navigation.top + navigation.bottom)
                    val headerCenterline = controls.top + controls.bottom
                    assertTrue(abs(headerCenterline - headingTitle.top - headingTitle.bottom) <= 1)
                    assertTrue(abs(headerCenterline - categories.top - categories.bottom) <= 1)
                    assertTrue(abs(flow.top + flow.bottom - heading.bottom - footer.top) <= 1)
                    assertTrue(headingTitle.right <= categories.left)
                    assertTrue(categories.right <= controls.left)
                    assertTrue(heading.bottom <= flow.top)
                    assertTrue(flow.bottom <= footer.top)
                    assertTrue(footer.bottom <= usable.bottom)
                    Log.i("TaktoLayoutTest", "$dimensions, heading $headingTitle / $categories / $controls, " +
                        "flow $flow, footer $mini / $caption / $navigation")
                    val right = ui.navigation.right
                    ui.footer.showTrack(false)
                    measure()
                    assertEquals(right, ui.navigation.right)
                    ui.mini.visibility = View.VISIBLE
                    measure()
                } else {
                    assertEquals(dp(8), ui.navigation.top - ui.mini.bottom)
                    assertEquals(ui.navigation.left, ui.mini.left)
                    assertEquals(insetLeft + dp(16), bounds(ui.navigation).left)
                    assertEquals(width - insetRight - dp(16), bounds(ui.navigation).right)
                    assertEquals(ui.navigation.right, ui.mini.right)
                    assertEquals(dp(36), ui.miniCover.width)
                    assertTrue(bounds(ui.miniTitle).right <= bounds(ui.toggle).left)
                }
                assertTrue(ui.flow.height > 0)
                if (w < h) assertTrue(ui.info.bottom <= ui.browse.height)
                assertTrue(ui.browse.bottom <= ui.footer.top)
                assertTrue(ui.toggle.width >= dp(48))
                val tabs = listOf(ui.navHome, ui.navLibrary, ui.navSearch, ui.navSettings)
                assertEquals(4, ui.navigation.childCount)
                assertTrue(tabs.all { it.width >= dp(48) && abs(it.width - ui.navHome.width) <= 1 })
                assertTrue(tabs.zipWithNext().all { (a, b) -> a.right <= b.left })
                assertTrue(ui.navLibrary.height >= dp(48) - 1)
                // A freshly restored footer must draw one selected segment on its first frame.
                val bitmap = android.graphics.Bitmap.createBitmap(ui.navigation.width, ui.navigation.height,
                    android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                for (target in tabs) {
                    ui.navigation.select(target)
                    ui.navigation.draw(canvas)
                    for (tab in tabs) {
                        val selected = tab === target
                        assertEquals(selected, tab.isSelected)
                        val fill = if (selected) R.color.player_graphite else R.color.takto_portrait_surface
                        assertEquals(context.getColor(fill), bitmap.getPixel((tab.left + tab.right) / 2,
                            tab.top + dp(2)))
                        val color = if (selected) R.color.player_champagne else R.color.takto_portrait_primary
                        assertEquals(context.getColor(color), tab.currentTextColor)
                        val icon = checkNotNull(tab.compoundDrawables[1])
                        assertEquals(dp(21), icon.bounds.width())
                        assertEquals(dp(21), icon.bounds.height())
                        // Check actual ink above the label, not just the presence of a drawable.
                        val center = (tab.left + tab.right) / 2
                        val ink = (tab.top + dp(7) until tab.top + dp(25)).any { y ->
                            (center - dp(10) until center + dp(10)).any { x ->
                                bitmap.getPixel(x, y) == context.getColor(color)
                            }
                        }
                        assertTrue("Missing icon above ${tab.text}", ink)
                    }
                }
                bitmap.recycle()
            }
        }
    }

    @Test fun movingIndicatorTracksRapidDestinationsWithoutMovingLabels() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var ui: ScreenLibraryBinding
            scenario.onActivity { activity ->
                ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.navLibrary.performClick()
            }
            val baselineDeadline = SystemClock.elapsedRealtime() + 4000
            var previousBounds: Rect? = null
            var stableSamples = 0
            while (stableSamples < 3 && SystemClock.elapsedRealtime() < baselineDeadline) {
                SystemClock.sleep(48)
                scenario.onActivity {
                    val nav = ui.navigation
                    val insets = ViewCompat.getRootWindowInsets(ui.root)
                    val ready = nav.indicatorPosition == 1f && nav.isLaidOut && nav.width > 0 && nav.height > 0 &&
                        !ui.root.isLayoutRequested && insets != null &&
                        !insets.isVisible(WindowInsetsCompat.Type.ime())
                    val bounds = if (ready) Rect(nav.left, nav.top, nav.right, nav.bottom) else null
                    stableSamples = if (bounds != null && bounds == previousBounds) stableSamples + 1 else 0
                    previousBounds = bounds
                }
            }
            assertTrue("Navigation geometry should settle before switching destinations", stableSamples >= 3)
            lateinit var original: Rect
            var baseline = 0
            scenario.onActivity {
                original = Rect(ui.navigation.left, ui.navigation.top, ui.navigation.right, ui.navigation.bottom)
                baseline = ui.navLibrary.baseline
                assertEquals(1f, ui.navigation.indicatorPosition, 0f)
                ui.navSettings.performClick()
                assertTrue(ui.navSettings.isSelected)
            }
            SystemClock.sleep(75)
            scenario.onActivity {
                val position = ui.navigation.indicatorPosition
                assertTrue(position in 1f..3f)
                ui.navHome.performClick()
                if (position < 3f) assertEquals(position, ui.navigation.indicatorPosition, 0.001f)
                assertTrue(ui.navHome.isSelected)
                ui.navLibrary.performClick()
                ui.navSearch.performClick()
                assertTrue(ui.navSearch.isSelected)
                assertFalse(ui.navSettings.isSelected)
            }
            val deadline = SystemClock.elapsedRealtime() + 4000
            var finished = false
            while (!finished && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(32)
                scenario.onActivity {
                    val nav = ui.navigation
                    assertTrue(nav.indicatorPosition in 0f..3f)
                    assertEquals(original, Rect(nav.left, nav.top, nav.right, nav.bottom))
                    assertEquals(baseline, ui.navLibrary.baseline)
                    finished = nav.indicatorPosition == 2f &&
                        ui.navSearch.currentTextColor == it.getColor(R.color.player_champagne)
                }
            }
            assertTrue(finished)
            scenario.onActivity {
                assertEquals(it.getColor(R.color.takto_portrait_primary), ui.navLibrary.currentTextColor)
            }
        }
    }

    @Test fun globalSearchDividersOnlyAppearBetweenGroups() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.navSearch.performClick()
                val page = activity.findViewById<GlobalSearchPage>(R.id.global_search)
                val entry = Album("a", "Sample", "Artist", false, emptyList())
                page.display(SearchGroups(listOf(entry), listOf(entry), listOf(entry), emptyList()))
                val list = page.findViewById<android.widget.ListView>(R.id.global_collections)
                var heading: View? = null
                val density = activity.resources.displayMetrics.density
                for (index in listOf(0, 2, 4, 0)) {
                    val view = list.adapter.getView(index, heading, list)
                    if (heading == null) view.layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
                    heading = view
                    view.measure(MeasureSpec.makeMeasureSpec((300 * density).roundToInt(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                    val pixels = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                    view.draw(android.graphics.Canvas(pixels))
                    val expected = if (index == 0) android.graphics.Color.TRANSPARENT else activity.getColor(R.color.player_graphite)
                    assertEquals(expected, pixels.getPixel(view.width / 2, (10 * density).roundToInt()))
                    pixels.recycle()
                }
            }
        }
    }

    @Test fun globalSearchQuerySurvivesDestinationsAndRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                ui.navSearch.performClick()
                assertTrue(ui.navSearch.isSelected)
                assertFalse(ui.browse.isShown)
                activity.findViewById<android.widget.EditText>(R.id.global_query).setText("page only")
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                assertTrue(ui.navSearch.isSelected)
                assertEquals(2f, ui.navigation.indicatorPosition, 0f)
                val field = activity.findViewById<android.widget.EditText>(R.id.global_query)
                assertEquals("page only", field.text.toString())
                ui.navLibrary.performClick()
                assertTrue(ui.browse.isShown)
                ui.navSearch.performClick()
                assertEquals("page only", field.text.toString())
                activity.findViewById<View>(R.id.global_clear).performClick()
                assertEquals("", field.text.toString())
            }
        }
    }

    @Test fun destinationsKeepLibraryAndStopHiddenMarquees() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var label: MetadataTextView
            lateinit var short: MetadataTextView
            scenario.onActivity { activity ->
                val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                assertTrue(ui.navHome.isSelected)
                ui.navLibrary.performClick()
                assertTrue(ui.navLibrary.isSelected)
                val selected = ui.flow.selected
                ui.navHome.performClick()
                assertTrue(ui.navHome.isSelected)
                assertEquals(View.GONE, ui.browse.visibility)
                ui.navSettings.performClick()
                assertTrue(ui.navSettings.isSelected)
                ui.navLibrary.performClick()
                assertSame(selected, ui.flow.selected)
                fun add(text: String): MetadataTextView {
                    val view = MetadataTextView(activity)
                    view.setSingleLine()
                    view.ellipsize = android.text.TextUtils.TruncateAt.END
                    view.text = text
                    activity.addContentView(view, ViewGroup.LayoutParams(260, 100))
                    return view
                }
                label = add("Long song name ".repeat(12))
                short = add("A")
            }
            SystemClock.sleep(500)
            scenario.onActivity { assertEquals(0f, label.offsetPx, 0f) }
            SystemClock.sleep(2000)
            scenario.onActivity {
                assertEquals(0f, short.offsetPx, 0f)
                assertTrue(label.offsetPx > 0)
                label.suspendScroll(true)
                assertEquals(0f, label.offsetPx, 0f)
            }
            SystemClock.sleep(1800)
            scenario.onActivity {
                assertEquals(0f, label.offsetPx, 0f)
                label.suspendScroll(false)
            }
            SystemClock.sleep(2200)
            scenario.onActivity {
                assertTrue(label.offsetPx > 0)
                label.text = "New song ".repeat(12)
                assertEquals(0f, label.offsetPx, 0f)
                label.visibility = View.GONE
            }
            SystemClock.sleep(1800)
            scenario.onActivity { assertEquals(0f, label.offsetPx, 0f) }
        }
    }
}
