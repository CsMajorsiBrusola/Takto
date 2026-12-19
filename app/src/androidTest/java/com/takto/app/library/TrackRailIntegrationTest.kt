package com.takto.app.library

import android.content.ContentValues
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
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
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.TaktoApplication
import com.takto.app.databinding.AlbumTrackBinding
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlayerViewModel
import com.takto.app.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.abs

class TrackRailIntegrationTest {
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
                    val case = RectF()
                    assertTrue(ui.trackCassette.currentCaseBounds(case))
                    val rail = rowBounds(ui.libraryStage, ui.trackList)
                    val rowHeight = context.resources.getDimensionPixelSize(R.dimen.library_track_row_height)
                    assertEquals(case.centerY(), rail.top + ui.trackList.paddingTop + rowHeight / 2f, 0.5f)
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

    @Test fun railFitsBetweenTheHeaderAndFooterAtCompactAndTabletSizes() {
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
                ui.root.setPadding(px(if (landscape) 36 else 0), px(24), 0, px(24))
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
                ui.root.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                ui.root.layout(0, 0, px(width), px(height))
                assertTrue(ui.trackList.width > 0 && ui.trackList.height >= rowHeight)
                val visibleLimit = 3 + ui.trackList.height / rowHeight
                assertTrue(ui.trackList.childCount in 1..visibleLimit)
                assertTrue(createdRows <= visibleLimit * 2)
                assertEquals(0, ui.detail.top)
                assertTrue(ui.libraryStage.bottom <= ui.footer.top)
                assertEquals(px(height) - ui.root.paddingBottom, ui.footer.bottom)
                val stage = ui.libraryStage
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    stage.offsetDescendantRectToMyCoords(view, it)
                }
                val anchor = bounds(ui.trackAnchor)
                val rail = bounds(ui.trackList)
                val painted = paintedCassette(ui.trackCassette)
                val case = RectF()
                assertTrue(ui.trackCassette.currentCaseBounds(case))
                assertTrue("Cassette draws within its pane at ${width}x$height", anchor.contains(painted))
                assertTrue(abs(case.centerX() - painted.exactCenterX()) <= 4)
                assertTrue(abs(case.centerY() - painted.exactCenterY()) <= 4)
                assertEquals(anchor.exactCenterX(), case.centerX(), 0.01f)
                assertEquals(anchor.exactCenterY(), case.centerY(), 0.01f)
                val back = bounds(ui.trackBack)
                assertEquals(ui.footer.paddingLeft, back.left)
                assertEquals(View.GONE, ui.trackShowAll.visibility)
                if (landscape) {
                    assertTrue(anchor.right <= rail.left)
                    val railAxis = rail.top + ui.trackList.paddingTop + rowHeight / 2f
                    assertEquals(case.centerY(), railAxis, 0.5f)
                    val caption = bounds(ui.trackCaption)
                    assertEquals(stage.width, caption.left + caption.right)
                    assertEquals(back.exactCenterY(), caption.exactCenterY(), 0.5f)
                } else {
                    assertTrue(anchor.bottom <= rail.top)
                    assertTrue(abs(rail.exactCenterX() - painted.exactCenterX()) <= 4)
                    val title = bounds(ui.trackAlbumTitle)
                    val artist = bounds(ui.trackAlbumArtist)
                    val stats = bounds(ui.trackAlbumStatistics)
                    val play = bounds(ui.trackPlay)
                    val shuffle = bounds(ui.trackShuffle)
                    val oldRemaining = ui.trackSelection.height - title.height() - artist.height() - stats.height() -
                        ui.trackPrimaryActions.height - px(4)
                    val oldAnchorHeight = minOf(px(184), (oldRemaining * .48f).roundToInt(), oldRemaining - px(52))
                    val oldCaseWidth = minOf(anchor.width() * .83f, oldAnchorHeight * .94f / 1.176f,
                        260f * context.resources.displayMetrics.density)
                    assertEquals("Cassette width preserved", oldCaseWidth, case.width(), .01f)
                    val buttonsBottom = maxOf(play.bottom, shuffle.bottom)
                    val gaps = listOf((title.top - painted.bottom).toFloat(), (artist.top - title.bottom).toFloat(),
                        (stats.top - artist.bottom).toFloat(), (minOf(play.top, shuffle.top) - stats.bottom).toFloat(),
                        (shuffle.left - play.right).toFloat(), (rail.top - buttonsBottom).toFloat())
                    val expected = listOf(18, 5, 5, 18, 10, 22)
                    Log.i("TaktoRailTest", "${width}x${height}dp portrait gaps in dp ${gaps.map { it / context.resources.displayMetrics.density }}, " +
                        "cassette $case, painted $painted, title $title, rail $rail")
                    assertEquals("No blank space above tracks", 0, ui.trackList.paddingTop)
                    assertEquals(0, ui.trackList.firstVisiblePosition)
                    val first = checkNotNull(ui.trackList.getChildAt(0))
                    assertEquals(0, first.top)
                    assertTrue(first.bottom <= ui.trackList.height)
                    gaps.zip(expected).forEachIndexed { index, (actual, target) ->
                        val name = "${width}x${height}dp gap ${index + 1}"
                        assertTrue(name, actual >= 0)
                        if (height > 480 || index == 4) {
                            val tolerance = if (index == 0) px(2).toFloat() else 1f
                            assertEquals(name, px(target).toFloat(), actual, tolerance)
                        }
                        else assertTrue(name, actual <= px(target) + 1f)
                    }
                }
                repeat(20) { ui.trackList.scrollListBy(rowHeight) }
                if (rowCount == 1) {
                    assertEquals(0, ui.trackList.focusedPosition)
                    assertEquals(0, ui.trackList.getChildAt(0).top)
                }
                Log.i("TaktoRailTest", "${width}x${height}dp cassette center (${case.centerX()}, ${case.centerY()}) " +
                    "rail $rail, back $back, ${ui.trackList.childCount} rows visible / $createdRows created")
                motion.dispose()
            }
        }
    }

    @Test fun opensTheSelectedAlbumAndPlaylistAndPlaysTheTappedTrackInListOrder() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val app = context.applicationContext as TaktoApplication
        val name = "RailFixture${SystemClock.elapsedRealtime()}"
        val playlist = PlaylistDraft(name = "$name Playlist")
        val destination = PlaylistDraft(name = "Rail action destination ${SystemClock.elapsedRealtime()}")
        val fixtures = mutableListOf<Uri>()
        try {
            repeat(12) { index ->
                val trackName = "$name ${index.toString().padStart(2, '0')} A long title for the " +
                    "cassette rail that must stay inside its available space"
                val uri = checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.Audio.Media.DISPLAY_NAME, "$trackName.wav")
                        put(MediaStore.Audio.Media.TITLE, trackName)
                        put(MediaStore.Audio.Media.ALBUM, name)
                        put(MediaStore.Audio.Media.ARTIST, name)
                        put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    }))
                fixtures += uri
                checkNotNull(resolver.openOutputStream(uri)).use(::writeWave)
            }
            fixtures.forEach { uri ->
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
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
                        activity.findViewById<View>(R.id.find).performClick()
                        activity.findViewById<View>(R.id.search_songs).performClick()
                        activity.findViewById<EditText>(R.id.query).setText("$name 07")
                    }
                    await("song search retains the studio album with one matching track") {
                        model.globalSearch.value?.matchingTracks?.get(album.key) == setOf(fixtures[7].toString())
                    }
                    val timeline = timelineConnection.get(10, TimeUnit.SECONDS)
                    val originalAlbumQueue = album.tracks.map(Track::uri)
                    val songIndex = originalAlbumQueue.indexOf(fixtures[7])
                    scenario.onActivity { activity ->
                        val flow = activity.findViewById<CassetteFlow>(R.id.flow)
                        assertEquals(album.key, flow.selected?.key)
                        flow.performClick()
                        assertRows(activity, listOf(fixtures[7]))
                    }
                    await("the seeded song row is laid out") {
                        var ready = false
                        scenario.onActivity { ready = rail(it).getChildAt(0) != null }
                        ready
                    }
                    tapRowControl(scenario, 0, R.id.title)
                    await("the song result starts playback") {
                        player.playback.state.value.let { it.isPlaying && it.mediaId == fixtures[7].toString() }
                    }
                    assertTimeline(scenario, timeline, originalAlbumQueue, songIndex)
                    scenario.onActivity { activity ->
                        activity.onBackPressedDispatcher.onBackPressed()
                        val flow = activity.findViewById<CassetteFlow>(R.id.flow)
                        val showAll = activity.findViewById<View>(R.id.track_show_all)
                        assertEquals(View.VISIBLE, showAll.visibility)
                        showAll.performClick()
                        assertRows(activity, album.tracks.map(Track::uri))
                        assertEquals(songIndex, rail(activity).focusedPosition)
                        assertEquals(View.GONE, showAll.visibility)
                        activity.findViewById<View>(R.id.track_back).performClick()
                        assertEquals("$name 07", activity.findViewById<EditText>(R.id.query).text.toString())
                        assertTrue(activity.findViewById<View>(R.id.search_songs).isSelected)
                        assertEquals(album.key, flow.selected?.key)
                        activity.findViewById<View>(R.id.cancel).performClick()
                        assertTrue(activity.findViewById<View>(R.id.category_albums).isSelected)
                        assertEquals(album.key, flow.selected?.key)
                        activity.findViewById<View>(R.id.category_playlists).performClick()
                        activity.findViewById<View>(R.id.find).performClick()
                        val query = activity.findViewById<EditText>(R.id.query)
                        assertEquals("", query.text.toString())
                        activity.findViewById<View>(R.id.search_playlists).performClick()
                        query.setText(name)
                    }
                    await("playlist title finds the original playlist within global search") {
                        model.globalSearch.value?.collections?.singleOrNull()?.key == "playlist:${playlist.id}"
                    }
                    assertTimeline(scenario, timeline, originalAlbumQueue, songIndex)
                    assertTrue(player.playback.state.value.willPlay)
                    scenario.onActivity { activity ->
                        player.playback.togglePlayback()
                        val flow = activity.findViewById<CassetteFlow>(R.id.flow)
                        assertEquals("playlist:${playlist.id}", flow.selected?.key)
                        flow.performClick()
                        assertRows(activity, playlistOrder)
                        val statistics = activity.findViewById<TextView>(R.id.track_album_statistics).text.toString()
                        val songs = activity.resources.getQuantityString(R.plurals.library_track_song_count,
                            playlistOrder.size, playlistOrder.size)
                        assertTrue(statistics.contains(songs))
                    }

                    scenario.onActivity { activity ->
                        assertEquals(View.GONE, activity.findViewById<View>(R.id.track_show_all).visibility)
                        assertRows(activity, playlistOrder)
                        assertEquals(name, activity.findViewById<EditText>(R.id.query).text.toString())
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
                                val last = rail.getChildAt(playlistOrder.lastIndex - rail.firstVisiblePosition)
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
                    swipeUp(scenario)
                    var focusedPosition = initialFocus
                    await("vertical swipe focuses a different track without starting playback") {
                        scenario.onActivity { focusedPosition = rail(it).focusedPosition }
                        focusedPosition != initialFocus
                    }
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
                                rail.getChildAt(targetPosition - rail.firstVisiblePosition) != null
                        }
                        restored
                    }
                    scenario.onActivity { activity ->
                        assertSame(player, ViewModelProvider(activity)[PlayerViewModel::class.java])
                        assertEquals(name, activity.findViewById<EditText>(R.id.query).text.toString())
                        assertEquals(name, model.state.value.browse.options.rawQuery)
                        assertTrue(activity.findViewById<View>(R.id.category_playlists).isSelected)
                        assertTrue(activity.findViewById<View>(R.id.search_playlists).isSelected)
                        assertRows(activity, playlistOrder)
                        val rail = rail(activity)
                        val row = checkNotNull(rail.getChildAt(targetPosition - rail.firstVisiblePosition))
                        val binding = AlbumTrackBinding.bind(row)
                        assertEquals(1f, row.alpha, 0f)
                        val stage = activity.findViewById<LibraryTrackStage>(R.id.library_stage)
                        val case = RectF()
                        assertTrue(activity.findViewById<TrackCassette>(R.id.track_cassette).currentCaseBounds(case))
                        val focused = rowBounds(stage, row)
                        val landscape = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        val railBounds = rowBounds(stage, rail)
                        val expectedCenter = if (landscape) case.centerY() else railBounds.exactCenterY()
                        Log.i("TaktoRailTest", "Focused row $targetPosition y=${focused.exactCenterY()}px; " +
                            "expected y=${expectedCenter}px, cassette y=${case.centerY()}px")
                        if (landscape) assertEquals(expectedCenter, focused.exactCenterY(), 0.5f)
                        else assertTrue(railBounds.contains(focused))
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
                    for (item in listOf(R.id.song_action_like, R.id.song_action_playlist, R.id.song_action_info,
                        R.id.song_action_next, R.id.song_action_queue)) {
                        onView(withId(item)).perform(scrollTo()).check(matches(isDisplayed()))
                    }
                    onView(withId(R.id.song_action_like)).perform(scrollTo(), click())
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_like)).check(matches(withText(R.string.song_action_unlike)))
                        .perform(scrollTo(), click())
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_playlist)).perform(scrollTo(), click())
                    onView(withText(destination.name)).perform(click())
                    await("track added to the chosen playlist") {
                        model.state.value.playlists.find { it.playlist.id == destination.id }?.songs
                            ?.singleOrNull()?.songUri == playlistOrder[targetPosition].toString()
                    }
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_info)).perform(scrollTo(), click())
                    onView(withText(R.string.song_action_info)).check(matches(isDisplayed()))
                    onView(withId(android.R.id.button1)).perform(click())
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
                    onView(withId(R.id.song_action_next)).perform(scrollTo(), click())
                    expected.add(current + 1, playlistOrder[targetPosition])
                    assertTimeline(scenario, timeline, expected, current)
                    openRowMenu(scenario, targetPosition)
                    onView(withId(R.id.song_action_queue)).perform(scrollTo(), click())
                    expected.add(playlistOrder[targetPosition])
                    assertTimeline(scenario, timeline, expected, current)

                    val restartPosition = playlistOrder.indexOf(fixtures[7])
                    scenario.onActivity { activity -> rail(activity).restoreFocus(restartPosition) }
                    await("playlist song can be selected") {
                        var ready = false
                        scenario.onActivity { activity ->
                            val rail = rail(activity)
                            ready = rail.getChildAt(restartPosition - rail.firstVisiblePosition) != null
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
                    onView(withId(R.id.song_action_next)).perform(scrollTo(), click())
                    val shuffledQueue = playlistOrder.toMutableList().apply { add(shuffledIndex + 1, fixtures[7]) }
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
                        if (player.playback.state.value.willPlay) player.playback.togglePlayback()
                        MediaController.releaseFuture(timelineConnection)
                        model.setBrowseOptions(originalOptions)
                    }
                }
            }
        } finally {
            context.getSharedPreferences("library_song_likes", Context.MODE_PRIVATE).edit().apply {
                fixtures.forEach { remove(it.toString()) }
            }.apply()
            runBlocking {
                app.playlistRepository.delete(playlist.id)
                app.playlistRepository.delete(destination.id)
            }
            fixtures.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun rail(activity: MainActivity): TrackRail = activity.findViewById(R.id.track_list)

    private fun tapRowControl(scenario: ActivityScenario<MainActivity>, position: Int, id: Int) {
        val visible = Rect()
        scenario.onActivity { activity ->
            val rail = rail(activity)
            val row = checkNotNull(rail.getChildAt(position - rail.firstVisiblePosition))
            val control = row.findViewById<View>(id)
            assertTrue("Row control must be visible for a real tap", control.getLocalVisibleRect(visible))
            val screen = IntArray(2).also(control::getLocationOnScreen)
            visible.offset(screen[0], screen[1])
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                visible.exactCenterX(), visible.exactCenterY(), 0)
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun openRowMenu(scenario: ActivityScenario<MainActivity>, position: Int) {
        scenario.onActivity {
            val rail = rail(it)
            val row = checkNotNull(rail.getChildAt(position - rail.firstVisiblePosition))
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

    private fun paintedCassette(view: View): Rect {
        // Sample the painted bounds on a smaller transparent surface.
        val step = 4
        val bitmap = Bitmap.createBitmap((view.width + step - 1) / step, (view.height + step - 1) / step,
            Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(1f / step, 1f / step)
        view.draw(canvas)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val bounds = Rect()
        pixels.forEachIndexed { index, pixel ->
            if ((pixel ushr 24) >= 128) {
                val x = index % bitmap.width * step
                val y = index / bitmap.width * step
                bounds.union(x, y, x + step, y + step)
            }
        }
        bitmap.recycle()
        assertTrue("Cassette overlay should render", !bounds.isEmpty)
        return bounds
    }

    private fun swipeUp(scenario: ActivityScenario<MainActivity>) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val location = IntArray(2)
        var x = 0f
        var startY = 0f
        var endY = 0f
        scenario.onActivity { activity ->
            val rail = rail(activity)
            rail.getLocationOnScreen(location)
            x = location[0] + rail.width * .5f
            startY = location[1] + rail.height * .8f
            endY = location[1] + rail.height * .2f
        }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, startY)
        for (step in 1..12) {
            SystemClock.sleep(20)
            send(MotionEvent.ACTION_MOVE, startY + (endY - startY) * step / 12)
        }
        send(MotionEvent.ACTION_UP, endY)
    }

    private fun assertRows(activity: MainActivity, expected: List<Uri>) {
        assertTrue(activity.findViewById<View>(R.id.detail).isShown)
        assertTrue(activity.findViewById<View>(R.id.heading).isShown || activity.findViewById<View>(R.id.search_bar).isShown)
        val rail = rail(activity)
        assertEquals(expected, (0 until rail.count).map { (rail.getItemAtPosition(it) as Track).uri })
    }

    private fun await(reason: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (!condition()) {
            assertTrue("Timed out waiting for $reason", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }

    private fun writeWave(output: OutputStream) {
        val sampleRate = 8_000
        val bytes = sampleRate * 2 * 15
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(bytes + 36)
            .put("WAVEfmt ".encodeToByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
            .put("data".encodeToByteArray()).putInt(bytes)
        output.write(header.array())
        output.write(ByteArray(bytes))
    }
}
