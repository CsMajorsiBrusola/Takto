package com.takto.app.library

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.text.Layout
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isClickable
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.TaktoApplication
import com.takto.app.library.db.TrackEntity
import com.takto.app.databinding.AlbumTrackBinding
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlayerViewModel
import com.takto.app.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.ceil

class TrackRailIntegrationTest {
    @get:Rule val flowLibraryView: TestRule = FlowLibraryViewRule()

    @Test fun trackSelectionExpandsOnlyTheWideMiniPlayerAndReturnsToBrowseBounds() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(320 to 480, 640 to 320, 1024 to 768, 800 to 1024)) {
                val landscape = width > height
                val wide = landscape || width >= 600
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(
                    Configuration().apply {
                        screenWidthDp = width
                        screenHeightDp = height
                        orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
                            else Configuration.ORIENTATION_PORTRAIT
                    }), R.style.Theme_Takto)
                val density = context.resources.displayMetrics.density
                fun px(dp: Int) = (dp * density).roundToInt()
                val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
                ui.root.setPadding(px(if (landscape) 36 else 0), px(24), px(if (landscape) 0 else 16), px(24))
                ui.message.visibility = View.GONE
                ui.footer.attachCaption(ui.info)
                ui.footer.showTrack(true)
                ui.miniTitle.text = "Long current track title ".repeat(8)
                ui.miniArtist.text = "Long current artist ".repeat(8)
                ui.flow.submit(listOf(Album("footer", "Footer", null, false, emptyList())),
                    "footer", LocalArtwork(context))
                val motion = TrackSelectionMotion(ui) {}
                fun measure() {
                    ui.root.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, px(width), px(height))
                }
                fun bounds(view: View) = rowBounds(ui.root, view)
                measure()
                val browseMini = bounds(ui.mini)
                val browseNav = bounds(ui.navigation)
                val browseTitleWidth = ui.miniTitle.width
                val browseArtistWidth = ui.miniArtist.width
                motion.show(open = true, animate = false)
                ui.footer.setTrackSelection(true)
                measure()
                val mini = bounds(ui.mini)
                val nav = bounds(ui.navigation)
                val footer = bounds(ui.footer)
                if (wide) {
                    assertEquals(footer.left + ui.footer.paddingLeft, mini.left)
                    assertEquals(footer.right - ui.footer.paddingRight, nav.right)
                    assertEquals(px(14), nav.left - mini.right)
                    assertEquals(mini.exactCenterY(), nav.exactCenterY(), 0f)
                    if (landscape) {
                        assertEquals(browseNav.width(), nav.width())
                        assertTrue(mini.width() > browseMini.width())
                        assertTrue(ui.miniTitle.width > browseTitleWidth && ui.miniArtist.width > browseArtistWidth)
                    } else {
                        // A wide portrait picker retains the existing inline footer.
                        assertEquals(px(268), nav.width())
                        assertEquals(footer.width() - 2 * px(16), browseNav.width())
                        assertEquals(browseMini.width(), browseNav.width())
                    }
                    assertTrue(bounds(ui.miniTitle).right <= bounds(ui.toggle).left)
                    assertTrue(bounds(ui.miniArtist).right <= bounds(ui.toggle).left)
                    assertTrue(ui.libraryStage.bottom <= ui.footer.top)
                    assertEquals(View.VISIBLE, ui.trackArtwork.visibility)
                    Log.i("TaktoRailTest", "${width}x${height}dp expanded mini $mini, nav $nav, " +
                        "title width ${ui.miniTitle.width}px (browse $browseTitleWidth px)")
                } else {
                    assertEquals(browseMini, mini)
                    assertEquals(browseNav, nav)
                    assertEquals(browseTitleWidth, ui.miniTitle.width)
                    assertEquals(browseArtistWidth, ui.miniArtist.width)
                }
                motion.show(open = false, animate = false)
                ui.footer.setTrackSelection(false)
                measure()
                assertEquals(browseMini, bounds(ui.mini))
                assertEquals(browseNav, bounds(ui.navigation))
                assertEquals(browseTitleWidth, ui.miniTitle.width)
                assertEquals(browseArtistWidth, ui.miniArtist.width)
                motion.dispose()
            }
        }
    }

    @Test fun railExtendsUnderTheFooterAndFinalRowClearsItAtCompactAndTabletSizes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(320 to 480, 360 to 760, 393 to 886, 640 to 320, 1024 to 768)) {
                val landscape = width > height
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(
                    Configuration().apply {
                        screenWidthDp = width
                        screenHeightDp = height
                        orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
                            else Configuration.ORIENTATION_PORTRAIT
                    }), R.style.Theme_Takto)
                fun px(dp: Int) = (dp * context.resources.displayMetrics.density).roundToInt()
                val ui = ScreenLibraryBinding.inflate(LayoutInflater.from(context))
                val rowHeight = context.resources.getDimensionPixelSize(R.dimen.library_track_row_height)
                var createdRows = 0
                val rowCount = if (width == 320) 1 else 1_000
                ui.trackList.adapter = object : BaseAdapter() {
                    override fun getCount() = rowCount
                    override fun getItem(position: Int) = position
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                        convertView ?: View(context).apply {
                            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
                            createdRows++
                        }
                }
                val statusPx = px(24)
                ui.root.setPadding(px(if (landscape) 36 else 0), 0, 0, px(24))
                ui.libraryStage.setTopEdge(statusPx, context.getColor(R.color.takto_portrait_surface))
                ui.message.visibility = View.GONE
                ui.footer.attachCaption(ui.info)
                ui.footer.showTrack(true)
                ui.trackAlbumTitle.text = "Selected album"
                ui.trackAlbumArtist.text = "Album artist"
                ui.trackAlbumStatistics.text = "Album · 12 songs · 48 min"
                ui.flow.submit(listOf(Album("geometry", "Geometry", null, false, emptyList())),
                    "geometry", LocalArtwork(context))
                val motion = TrackSelectionMotion(ui) {}
                motion.show(open = true, animate = false)
                fun measure() {
                    ui.root.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, px(width), px(height))
                }
                measure()
                val footerHeight = ui.footer.height
                ui.libraryStage.setFooterOverlap(footerHeight, extendBrowse = false)
                ui.trackList.setBottomClearance(footerHeight)
                ui.footer.layoutParams = (ui.footer.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                    topMargin = -footerHeight
                }
                measure()
                assertTrue(ui.trackList.width > 0 && ui.trackList.height >= rowHeight)
                val visibleLimit = 3 + ui.trackList.height / rowHeight
                assertTrue(ui.trackList.childCount in 1..visibleLimit)
                assertTrue(createdRows <= visibleLimit * 2)
                assertEquals(0, ui.detail.top)
                assertEquals(ui.footer.bottom, ui.libraryStage.bottom)
                assertEquals(px(height) - ui.root.paddingBottom, ui.footer.bottom)
                val stage = ui.libraryStage
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    stage.offsetDescendantRectToMyCoords(view, it)
                }
                val anchor = bounds(ui.trackAnchor)
                val rail = bounds(ui.trackList)
                val back = bounds(ui.trackBack)
                assertEquals(ui.footer.paddingLeft, back.left)
                assertEquals(0, rail.top)
                assertTrue(back.top >= statusPx)
                assertEquals(bounds(ui.detail), bounds(ui.trackArtwork))
                if (landscape) {
                    assertTrue(anchor.right <= rail.left)
                    assertEquals(0, ui.trackList.artworkHeader.layoutParams.height)
                } else {
                    val caption = bounds(ui.trackCaption)
                    val actions = bounds(ui.trackPrimaryActions)
                    val header = bounds(ui.trackList.artworkHeader)
                    assertTrue(header.height() > 0)
                    assertTrue(anchor.bottom <= caption.top)
                    assertTrue(caption.bottom <= actions.top)
                    assertEquals(px(24), header.bottom - actions.bottom)
                    assertEquals(rail.top + ui.trackList.paddingTop, header.top)
                    assertEquals(0, ui.trackList.firstVisiblePosition)
                    val first = checkNotNull(trackRow(ui.trackList, 0))
                    assertEquals(header.bottom, bounds(first).top)
                    assertTrue(bounds(first).bottom <= rail.bottom)
                }
                repeat(20) { ui.trackList.scrollListBy(rowHeight) }
                if (landscape) {
                    assertTrue(ui.trackBelowCassette.translationY == 0f)
                    assertEquals(0, ui.trackArtwork.scrollOffsetPx)
                }
                if (rowCount == 1) assertEquals(0, ui.trackList.focusedPosition)
                fun rootBounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    ui.root.offsetDescendantRectToMyCoords(view, it)
                }
                assertEquals(ui.footer.bottom, rootBounds(ui.trackList).bottom)
                var scrollSteps = 0
                while (scrollSteps < rowCount * 2 &&
                    (trackRow(ui.trackList, rowCount - 1)?.bottom ?: Int.MAX_VALUE) >
                    ui.trackList.height - ui.trackList.paddingBottom) {
                    ui.trackList.scrollListBy(rowHeight)
                    scrollSteps++
                }
                val last = checkNotNull(trackRow(ui.trackList, rowCount - 1)) {
                    "Final track missing after $scrollSteps scroll steps at ${width}x${height}dp. " +
                        "Last visible adapter position: ${ui.trackList.lastVisiblePosition}."
                }
                assertTrue("Final track bottom ${rootBounds(last).bottom} overlaps footer top ${ui.footer.top} " +
                    "at ${width}x${height}dp (rail height ${ui.trackList.height}, padding ${ui.trackList.paddingBottom})",
                    rootBounds(last).bottom <= ui.footer.top)
                motion.dispose()
            }
        }
    }

    @Test fun browseGridAndListReserveFooterClearanceWithoutClippingTheViewport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(390 to 600, 840 to 320)) {
                val configuration = Configuration().apply {
                    screenWidthDp = width
                    screenHeightDp = height
                    orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE
                        else Configuration.ORIENTATION_PORTRAIT
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(configuration),
                    R.style.Theme_Takto)
                fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
                val items = List(12) { Album("browse-$it", "Album $it", "Artist", false, emptyList()) }
                for (grid in listOf(true, false)) {
                    val list = LibraryBrowseList(context, grid, LocalArtwork(context)) {}
                    val footer = dp(56)
                    list.setFooterClearance(footer)
                    list.submit(items, null)
                    list.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY))
                    list.layout(0, 0, dp(width), dp(height))
                    assertFalse(list.clipToPadding)
                    assertTrue(list.paddingBottom > footer)
                    repeat(90) { list.scrollListBy(dp(48)) }
                    assertEquals(items.lastIndex, list.lastVisiblePosition)
                    val last = list.getChildAt(list.childCount - 1)
                    assertTrue(last.bottom <= list.height - footer)
                }
            }
        }
    }

    @Test fun opensTheSelectedAlbumAndPlaylistAndPlaysTheTappedTrackInListOrder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as TaktoApplication
        val name = "RailFixture${SystemClock.elapsedRealtime()}"
        val playlist = PlaylistDraft(name = "$name Playlist")
        val destination = PlaylistDraft(name = "Rail action destination ${SystemClock.elapsedRealtime()}")
        val fixtures = mutableListOf<Uri>()
        val audio = PrivateAudioFixtures(context, "track-rail")
        try {
            app.instrumentationAudioItems = List(12) { index ->
                val trackName = "$name ${index.toString().padStart(2, '0')} A long title for the " +
                    "cassette rail that must stay inside its available space"
                val uri = audio.silentWave(trackName, sampleRate = 8_000, seconds = 15)
                fixtures += uri
                val indexed = IndexedTrackMetadata(title = trackName, artist = name, album = name)
                TrackEntity(
                    volume = "takto-test",
                    mediaStoreId = index.toLong(),
                    contentUri = uri.toString(),
                    indexed = indexed,
                    title = trackName,
                    artistCredit = TrackMetadataResolver.resolve(indexed, null).artistCredit,
                    album = name,
                    albumId = 1,
                    durationMs = 15_000,
                    resolverVersion = TrackMetadataResolver.VERSION,
                )
            }
            val playlistOrder = fixtures.asReversed()
            playlist.songs.addAll(playlistOrder.map(Uri::toString))
            runBlocking {
                app.playlistRepository.save(playlist)
                app.playlistRepository.save(destination)
            }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: LibraryViewModel
                lateinit var player: PlayerViewModel
                lateinit var originalOptions: LibraryBrowseOptions
                lateinit var timelineConnection: ListenableFuture<MediaController>
                scenario.onActivity { activity ->
                    activity.findViewById<View>(R.id.nav_library).performClick()
                    model = ViewModelProvider(activity)[LibraryViewModel::class.java]
                    player = ViewModelProvider(activity)[PlayerViewModel::class.java]
                    originalOptions = model.state.value.browse.options
                    model.setBrowseOptions(LibraryBrowseOptions(rawQuery = name))
                    model.refresh(true)
                    player.playback.connect()
                    timelineConnection = MediaController.Builder(activity,
                        SessionToken(activity, ComponentName(activity, PlaybackService::class.java))).buildAsync()
                    activity.findViewById<View>(R.id.category_albums).performClick()
                }
                try {
                    await("fixture indexed and playback connected") {
                        val state = model.state.value
                        !state.isLoading && !state.browse.isUpdating && player.playback.state.value.isConnected &&
                            fixtures.all { uri -> state.browse.displayedTracks.any { it.uri == uri } }
                    }
                    await("fixture album displayed in the cassette flow") {
                        var ready = false
                        scenario.onActivity { activity ->
                            val flow = activity.findViewById<CassetteFlow>(R.id.flow)
                            ready = flow.isShown && flow.selected?.tracks?.any { it.uri in fixtures } == true
                        }
                        ready
                    }
                    lateinit var album: Album
                    scenario.onActivity { activity ->
                        val flow = activity.findViewById<CassetteFlow>(R.id.flow)
                        album = checkNotNull(flow.selected)
                        assertTrue(album.tracks.any { it.uri in fixtures })
                        flow.performClick()
                        assertRows(activity, album.tracks.map(Track::uri))
                        repeat(3) {
                            activity.onBackPressedDispatcher.onBackPressed()
                            assertEquals(album.key, flow.selected?.key)
                            flow.performClick()
                            assertRows(activity, album.tracks.map(Track::uri))
                        }
                        activity.onBackPressedDispatcher.onBackPressed()
                        flow.performClick()
                    }
                    val timeline = timelineConnection.get(10, TimeUnit.SECONDS)
                    val originalAlbumQueue = album.tracks.map(Track::uri)
                    val songIndex = originalAlbumQueue.indexOf(fixtures[7])
                    scenario.onActivity { rail(it).restoreFocus(songIndex) }
                    await("the seeded song row is laid out") {
                        var ready = false
                        scenario.onActivity { ready = trackRow(rail(it), songIndex) != null }
                        ready
                    }
                    tapRowControl(scenario, songIndex, R.id.title)
                    await("the album song starts playback") {
                        player.playback.state.value.let { it.isPlaying && it.mediaId == fixtures[7].toString() }
                    }
                    assertTimeline(scenario, timeline, originalAlbumQueue, songIndex)
                    scenario.onActivity { activity ->
                        activity.onBackPressedDispatcher.onBackPressed()
                        activity.findViewById<View>(R.id.nav_search).performClick()
                        activity.findViewById<EditText>(R.id.global_query).setText(playlist.name)
                    }
                    await("playlist title finds the original playlist within global search") {
                        var ready = false
                        scenario.onActivity { activity ->
                            val list = activity.findViewById<ListView>(R.id.global_collections)
                            ready = list.isShown && list.childCount == 2
                        }
                        ready
                    }
                    assertTimeline(scenario, timeline, originalAlbumQueue, songIndex)
                    assertTrue(player.playback.state.value.willPlay)
                    scenario.onActivity { activity ->
                        player.playback.togglePlayback()
                        val list = activity.findViewById<ListView>(R.id.global_collections)
                        assertTrue(list.getChildAt(1).performClick())
                        assertRows(activity, playlistOrder)
                        val statistics = activity.findViewById<TextView>(R.id.track_album_statistics).text.toString()
                        val songs = activity.resources.getQuantityString(R.plurals.library_track_song_count,
                            playlistOrder.size, playlistOrder.size)
                        assertTrue(statistics.contains(songs))
                    }

                    scenario.onActivity { activity ->
                        assertRows(activity, playlistOrder)
                        assertEquals(playlist.name, activity.findViewById<EditText>(R.id.global_query).text.toString())
                    }

                    await("playlist track rail laid out") {
                        var laidOut = false
                        scenario.onActivity { activity -> laidOut = rail(activity).childCount > 0 }
                        laidOut
                    }
                    var portrait = false
                    scenario.onActivity {
                        portrait = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                        if (portrait) rail(it).restoreFocus(playlistOrder.lastIndex)
                    }
                    if (portrait) {
                        await("last portrait row focused without trailing padding") {
                            var atEnd = false
                            scenario.onActivity {
                                val rail = rail(it)
                                val last = trackRow(rail, playlistOrder.lastIndex)
                                atEnd = rail.focusedPosition == playlistOrder.lastIndex &&
                                    last != null && abs(last.bottom - rail.height) <= 1
                            }
                            atEnd
                        }
                        scenario.onActivity { rail(it).restoreFocus(0) }
                        await("first portrait row returned to the rail start") {
                            var atStart = false
                            scenario.onActivity {
                                val rail = rail(it)
                                atStart = rail.firstVisiblePosition == 0 && rail.getChildAt(0)?.top == 0
                            }
                            atStart
                        }
                    }
                    val initialPlayback = player.playback.state.value
                    var initialFocus = -1
                    scenario.onActivity {
                        initialFocus = rail(it).focusedPosition
                        assertEquals("New playlist opens on its first track", 0, initialFocus)
                    }
                    var focusedPosition = initialFocus
                    var railState = ""
                    for (attempt in 1..4) {
                        swipeUp(scenario)
                        SystemClock.sleep(350)
                        scenario.onActivity {
                            val rail = rail(it)
                            focusedPosition = rail.focusedPosition
                            railState = "first visible=${rail.firstVisiblePosition}, hero top=${rail.artworkHeader.top}, " +
                                "hero height=${rail.artworkHeader.height}, focus=$focusedPosition"
                        }
                        if (focusedPosition != initialFocus) break
                    }
                    assertTrue("Vertical swipes did not move track focus ($railState)", focusedPosition != initialFocus)
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    SystemClock.sleep(800)
                    scenario.onActivity { focusedPosition = rail(it).focusedPosition }
                    val targetPosition = if (focusedPosition < playlistOrder.lastIndex - 1) focusedPosition + 1
                        else focusedPosition - 1
                    scenario.onActivity { activity ->
                        val code = if (targetPosition > focusedPosition) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                        assertTrue(rail(activity).onKeyDown(code, KeyEvent(KeyEvent.ACTION_DOWN, code)))
                    }
                    await("keyboard focuses row $targetPosition from $focusedPosition") {
                        var actual = -1
                        scenario.onActivity { actual = rail(it).focusedPosition }
                        actual == targetPosition
                    }
                    assertEquals(initialPlayback.mediaId, player.playback.state.value.mediaId)
                    assertEquals(initialPlayback.willPlay, player.playback.state.value.willPlay)

                    var orientation = Configuration.ORIENTATION_PORTRAIT
                    scenario.onActivity { activity ->
                        val landscape = activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
                        orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                        activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    await("rotation preserved the playlist rail and focus") {
                        var restored = false
                        scenario.onActivity { activity ->
                            val rail = rail(activity)
                            restored = activity.resources.configuration.orientation == orientation &&
                                activity.findViewById<View>(R.id.detail).isShown && rail.focusedPosition == targetPosition &&
                                trackRow(rail, targetPosition) != null
                        }
                        restored
                    }
                    scenario.onActivity { activity ->
                        assertSame(player, ViewModelProvider(activity)[PlayerViewModel::class.java])
                        assertEquals(playlist.name, activity.findViewById<EditText>(R.id.global_query).text.toString())
                        assertEquals(name, model.state.value.browse.options.rawQuery)
                        assertTrue(activity.findViewById<View>(R.id.nav_search).isSelected)
                        assertRows(activity, playlistOrder)
                        val rail = rail(activity)
                        val row = checkNotNull(trackRow(rail, targetPosition))
                        val binding = AlbumTrackBinding.bind(row)
                        assertEquals(1f, row.alpha, 0f)
                        val stage = activity.findViewById<LibraryTrackStage>(R.id.library_stage)
                        val focused = rowBounds(stage, row)
                        val railBounds = rowBounds(stage, rail)
                        assertTrue(railBounds.contains(focused))
                        assertTrue(binding.title.text.length > 60)
                        val number = rowBounds(row, binding.number)
                        val title = rowBounds(row, binding.title)
                        val duration = rowBounds(row, binding.duration)
                        val options = rowBounds(row, binding.trackRowOptions)
                        val density = activity.resources.displayMetrics.density
                        val minimumTarget = (48 * density).roundToInt()
                        assertTrue(number.width() > 0 && number.right <= title.left)
                        assertTrue(title.width() > 0 && title.right <= duration.left)
                        assertEquals(duration.right, options.left)
                        assertTrue(options.width() >= minimumTarget && options.height() >= minimumTarget)
                        assertTrue(options.right <= row.width)
                        assertTrue(binding.duration.text.isNotEmpty())
                    }
                    openRowMenu(scenario, targetPosition)
                    val actionOrder = listOf(
                        R.id.song_action_album, R.id.song_action_artist, R.id.song_action_like,
                        R.id.song_action_playlist, R.id.song_action_next, R.id.song_action_queue, R.id.song_action_info,
                    )
                    onView(withId(R.id.song_action_like)).check { view, missing ->
                        if (missing != null) throw missing
                        val groups = (view.parent as ViewGroup).parent as ViewGroup
                        val rows = (0 until groups.childCount).flatMap { groupIndex ->
                            val group = groups.getChildAt(groupIndex) as ViewGroup
                            (0 until group.childCount).map { group.getChildAt(it) as TextView }
                        }
                        assertEquals(actionOrder, rows.map { it.id })
                        val contentWidth = rows.maxOf { row ->
                            ceil(Layout.getDesiredWidth(row.text, row.paint).toDouble()).toInt() +
                                row.compoundPaddingStart + row.compoundPaddingEnd
                        }
                        assertEquals(groups.paddingStart, groups.paddingEnd)
                        assertTrue(groups.width <= contentWidth + groups.paddingStart + groups.paddingEnd + 2)
                        assertTrue(rows.all { it.compoundDrawablesRelative[0] != null })
                    }
                    for (item in actionOrder) {
                        onView(withId(item)).perform(scrollTo()).check(matches(isDisplayed()))
                    }
                    val selectedUri = playlistOrder[targetPosition].toString()
                    val currentBeforeMenuAction = player.playback.state.value.mediaId
                    onView(withId(R.id.song_action_like)).perform(activateAction)
                    await("the selected song was liked") { selectedUri in model.state.value.likedSongUris }
                    assertEquals(currentBeforeMenuAction, player.playback.state.value.mediaId)
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_like)).check(matches(withText(R.string.song_action_unlike)))
                        .perform(activateAction)
                    await("the selected song was unliked") { selectedUri !in model.state.value.likedSongUris }
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_playlist)).perform(activateAction)
                    onView(withText(destination.name)).inRoot(isDialog()).perform(selectPlaylist)
                    await("track added to the chosen playlist") {
                        model.state.value.playlists.find { it.playlist.id == destination.id }?.songs
                            ?.singleOrNull()?.songUri == playlistOrder[targetPosition].toString()
                    }
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_info)).perform(activateAction)
                    onView(withText(R.string.song_action_info)).inRoot(isDialog()).check(matches(isDisplayed()))
                    onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(activateAction)
                    tapRowControl(scenario, targetPosition, R.id.title)
                    await("title tap starts the selected track") {
                        player.playback.state.value.let { it.isPlaying && it.mediaId == playlistOrder[targetPosition].toString() }
                    }
                    assertTimeline(scenario, timeline, playlistOrder, targetPosition)
                    scenario.onActivity { player.playback.next() }
                    await("next track follows displayed playlist order") {
                        player.playback.state.value.mediaId == playlistOrder[targetPosition + 1].toString()
                    }
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    await("loaded mini-player expands on the wide track screen") {
                        var aligned = false
                        scenario.onActivity { activity ->
                            val footer = activity.findViewById<ViewGroup>(R.id.footer)
                            val mini = activity.findViewById<View>(R.id.mini)
                            val nav = activity.findViewById<View>(R.id.navigation)
                            val gap = activity.resources.getDimensionPixelSize(R.dimen.footer_track_pill_gap)
                            aligned = activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE ||
                                (mini.isShown && mini.left == footer.paddingLeft &&
                                    nav.right == footer.width - footer.paddingRight && nav.left - mini.right == gap)
                        }
                        aligned
                    }
                    val current = targetPosition + 1
                    val expected = playlistOrder.toMutableList()
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_next)).perform(activateAction)
                    expected.add(current + 1, playlistOrder[targetPosition])
                    assertTimeline(scenario, timeline, expected, current)
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_queue)).perform(activateAction)
                    expected.add(playlistOrder[targetPosition])
                    assertTimeline(scenario, timeline, expected, current)

                    val restartPosition = playlistOrder.indexOf(fixtures[7])
                    scenario.onActivity { activity -> rail(activity).restoreFocus(restartPosition) }
                    await("playlist song can be selected") {
                        var ready = false
                        scenario.onActivity { activity ->
                            val rail = rail(activity)
                            ready = trackRow(rail, restartPosition) != null
                        }
                        ready
                    }
                    tapRowControl(scenario, restartPosition, R.id.title)
                    assertTimeline(scenario, timeline, playlistOrder, restartPosition)
                    scenario.onActivity { activity ->
                        activity.onBackPressedDispatcher.onBackPressed()
                        activity.findViewById<View>(R.id.track_shuffle).performClick()
                    }
                    await("Shuffle activates the full playlist") {
                        player.playback.state.value.let { it.shuffleEnabled && it.isPlaying }
                    }
                    var shuffledIndex = 0
                    scenario.onActivity { activity ->
                        shuffledIndex = timeline.currentMediaItemIndex
                        activity.onBackPressedDispatcher.onBackPressed()
                    }
                    openRowMenu(scenario, 0)
                    onView(withId(R.id.song_action_next)).perform(activateAction)
                    val shuffledQueue = playlistOrder.toMutableList().apply { add(shuffledIndex + 1, playlistOrder[0]) }
                    assertTimeline(scenario, timeline, shuffledQueue, shuffledIndex)
                    scenario.onActivity { player.playback.next() }
                    assertTimeline(scenario, timeline, shuffledQueue, shuffledIndex + 1)
                    scenario.onActivity { activity ->
                        activity.findViewById<View>(R.id.track_play).performClick()
                    }
                    await("Play all clears shuffle") { !player.playback.state.value.shuffleEnabled }
                    assertTimeline(scenario, timeline, playlistOrder, 0)
                } finally {
                    scenario.onActivity {
                        if (timelineConnection.isDone && !timelineConnection.isCancelled) {
                            runCatching { timelineConnection.get().clearMediaItems() }
                        }
                        MediaController.releaseFuture(timelineConnection)
                        model.setBrowseOptions(originalOptions)
                    }
                }
            }
        } finally {
            context.getSharedPreferences("library_song_likes", Context.MODE_PRIVATE).edit().apply {
                fixtures.forEach { remove(it.toString()) }
            }.apply()
            app.instrumentationAudioItems = emptyList()
            try {
                runBlocking {
                    app.playlistRepository.delete(playlist.id)
                    app.playlistRepository.delete(destination.id)
                    app.libraryRepository.refresh(force = true)
                    app.playbackSessionStore.clear()
                }
            } finally {
                audio.close()
            }
        }
    }

    private fun rail(activity: MainActivity): TrackRail = activity.findViewById(R.id.track_list)

    private val activateAction = object : ViewAction {
        override fun getConstraints() = isClickable()
        override fun getDescription() = "activate the song menu item"
        override fun perform(uiController: UiController, view: View) {
            assertTrue(view.performClick())
            uiController.loopMainThreadUntilIdle()
        }
    }

    private val selectPlaylist = object : ViewAction {
        override fun getConstraints() = isDisplayed()
        override fun getDescription() = "select the playlist dialog row"
        override fun perform(uiController: UiController, view: View) {
            val row = view.parent as View
            val list = row.parent as ListView
            val position = list.getPositionForView(row)
            assertTrue(list.performItemClick(row, position, list.getItemIdAtPosition(position)))
            uiController.loopMainThreadUntilIdle()
        }
    }

    private fun tapRowControl(scenario: ActivityScenario<MainActivity>, position: Int, id: Int) {
        awaitTrackInput(scenario)
        scenario.onActivity { activity ->
            val rail = rail(activity)
            val row = checkNotNull(trackRow(rail, position))
            val footer = activity.findViewById<View>(R.id.footer)
            val rowTop = IntArray(2).also(row::getLocationOnScreen)[1]
            val footerTop = IntArray(2).also(footer::getLocationOnScreen)[1]
            val overlap = rowTop + row.height - footerTop
            if (overlap > 0) rail.scrollListBy(overlap)
        }
        awaitTrackInput(scenario)
        scenario.onActivity { activity ->
            val rail = rail(activity)
            val row = checkNotNull(trackRow(rail, position))
            val control = row.findViewById<View>(id)
            val target = Rect()
            assertTrue("Row control must be visible for a tap", control.getLocalVisibleRect(target))
            val decor = activity.window.decorView
            val origin = IntArray(2).also(decor::getLocationOnScreen)
            val screen = IntArray(2).also(control::getLocationOnScreen)
            target.offset(screen[0] - origin[0], screen[1] - origin[1])
            val footerTop = IntArray(2).also(activity.findViewById<View>(R.id.footer)::getLocationOnScreen)[1]
            assertTrue("Track $position control must clear the floating pills for a tap",
                target.bottom <= footerTop - origin[1])
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    target.exactCenterX(), target.exactCenterY(), 0)
                try {
                    assertTrue("The app window should handle the track tap", decor.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
        }
    }

    private fun openRowMenu(scenario: ActivityScenario<MainActivity>, position: Int) {
        scenario.onActivity {
            val rail = rail(it)
            if (trackRow(rail, position) == null) rail.restoreFocus(position)
        }
        await("track $position is visible before opening its menu") {
            var visible = false
            scenario.onActivity { visible = trackRow(rail(it), position)?.isShown == true }
            visible
        }
        scenario.onActivity {
            val rail = rail(it)
            val row = checkNotNull(trackRow(rail, position))
            assertTrue(row.findViewById<View>(R.id.track_row_options).performClick())
        }
    }

    private fun assertTimeline(scenario: ActivityScenario<MainActivity>, controller: MediaController,
        expected: List<Uri>, index: Int) {
        await("media queue contains ${expected.size} entries with index $index") {
            var matches = false
            scenario.onActivity {
                matches = controller.mediaItemCount == expected.size && controller.currentMediaItemIndex == index &&
                    expected.indices.all { controller.getMediaItemAt(it).mediaId == expected[it].toString() }
            }
            matches
        }
    }

    private fun rowBounds(row: View, child: View) = Rect(0, 0, child.width, child.height).also {
        (row as android.view.ViewGroup).offsetDescendantRectToMyCoords(child, it)
    }

    private fun trackRow(rail: TrackRail, position: Int): View? =
        rail.getChildAt(rail.adapterPosition(position) - rail.firstVisiblePosition)

    private fun swipeUp(scenario: ActivityScenario<MainActivity>) {
        awaitTrackInput(scenario)
        val location = IntArray(2)
        var x = 0f
        var startY = 0f
        var endY = 0f
        scenario.onActivity { activity ->
            val rail = rail(activity)
            val decor = activity.window.decorView
            val origin = IntArray(2).also(decor::getLocationOnScreen)
            rail.getLocationOnScreen(location)
            location[0] -= origin[0]
            location[1] -= origin[1]
            x = location[0] + rail.width * .5f
            startY = location[1] + rail.height * .8f
            endY = location[1] + rail.height * .2f
        }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            scenario.onActivity { activity ->
                try {
                    assertTrue("The app window should handle the track swipe",
                        activity.window.decorView.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
        }
        send(MotionEvent.ACTION_DOWN, startY)
        for (step in 1..12) {
            SystemClock.sleep(20)
            send(MotionEvent.ACTION_MOVE, startY + (endY - startY) * step / 12)
        }
        send(MotionEvent.ACTION_UP, endY)
    }

    private fun awaitTrackInput(scenario: ActivityScenario<MainActivity>) {
        await("the track rail window has focus and the keyboard is hidden") {
            var ready = false
            scenario.onActivity { activity ->
                val rail = rail(activity)
                val insets = ViewCompat.getRootWindowInsets(rail)
                ready = rail.hasWindowFocus() && rail.isShown && !rail.isLayoutRequested &&
                    insets?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
            ready
        }
    }

    private fun assertRows(activity: MainActivity, expected: List<Uri>) {
        assertTrue(activity.findViewById<View>(R.id.detail).isShown)
        val rail = rail(activity)
        assertEquals(expected, (rail.headerViewsCount until rail.count).map { (rail.getItemAtPosition(it) as Track).uri })
    }

    private fun await(reason: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (!condition()) {
            assertTrue("Timed out waiting for $reason", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }
}
