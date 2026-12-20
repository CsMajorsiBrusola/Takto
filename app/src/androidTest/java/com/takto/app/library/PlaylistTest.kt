package com.takto.app.library

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.pressBack
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.espresso.matcher.ViewMatchers.isClickable
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.library.db.TaktoDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

class PlaylistTest {
    @get:Rule val flowLibraryView: TestRule = FlowLibraryViewRule()

    @Test fun playlistCreationSheetKeepsDraftWhenActivityIsRecreated() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                openCreation(activity)
                val draft = checkNotNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft)
                draft.name = "Rotation mix"
                draft.songs.add("content://media/external/audio/media/42")
                draft.framing.zoom = 1.5f
            }
            scenario.recreate()
            onView(withHint("Playlist name")).inRoot(isDialog()).check(matches(withText("Rotation mix")))
            scenario.onActivity { activity ->
                val draft = checkNotNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft)
                assertEquals(1, draft.songs.size)
                assertEquals(1.5f, draft.framing.zoom, 0f)
            }
        }
    }

    @Test fun onlyTheCassetteOpensCreationAndPristineDraftsCloseWithoutPrompt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity(::openCreation)
            onView(withContentDescription("Close")).inRoot(isDialog()).perform(activate)
            onView(withText("Discard changes?")).check(doesNotExist())
            scenario.onActivity { activity ->
                assertNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft)
                openCreation(activity)
            }
            onView(withHint("Playlist name")).inRoot(isDialog()).perform(backFromDialog)
            onView(withText("Discard changes?")).check(doesNotExist())
            scenario.onActivity { activity ->
                assertNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft)
            }
        }
    }

    @Test fun changedDraftAsksBeforeDiscardingAndCanReturnToEditing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                openCreation(activity)
                checkNotNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft).name = "Keep this mix"
            }
            onView(withHint("Playlist name")).inRoot(isDialog()).perform(backFromDialog)
            onView(withText("Discard changes?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Keep editing")).inRoot(isDialog()).perform(activate)
            onView(withHint("Playlist name")).inRoot(isDialog()).check(matches(withText("Keep this mix")))
            onView(withContentDescription("Close")).inRoot(isDialog()).perform(activate)
            onView(withText("Discard")).inRoot(isDialog()).perform(activate)
            scenario.onActivity { activity ->
                assertNull(ViewModelProvider(activity)[LibraryViewModel::class.java].playlistDraft)
            }
        }
    }

    private val backFromDialog = object : ViewAction {
        private val back = pressBack()

        override fun getConstraints() = back.constraints
        override fun getDescription() = "press Back after the playlist dialog has focus and the keyboard is hidden"

        override fun perform(uiController: UiController, view: View) {
            val deadline = SystemClock.elapsedRealtime() + 4000
            val ime = WindowInsetsCompat.Type.ime()
            while (SystemClock.elapsedRealtime() < deadline) {
                val insets = ViewCompat.getRootWindowInsets(view)
                if (view.hasWindowFocus() && insets != null) {
                    if (!insets.isVisible(ime)) {
                        if (Build.VERSION.SDK_INT >= 36) {
                            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                            assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                            val dismissalDeadline = SystemClock.elapsedRealtime() + 4000
                            while (view.isAttachedToWindow && SystemClock.elapsedRealtime() < dismissalDeadline) {
                                uiController.loopMainThreadForAtLeast(32)
                            }
                            assertFalse("System Back did not dismiss the original playlist dialog", view.isAttachedToWindow)
                        } else {
                            back.perform(uiController, view)
                        }
                        return
                    }
                    ViewCompat.getWindowInsetsController(view)?.hide(ime)
                }
                uiController.loopMainThreadForAtLeast(32)
            }
            fail("Playlist dialog did not gain focus with keyboard hidden before pressing Back")
        }
    }

    private val activate = object : ViewAction {
        override fun getConstraints() = isClickable()
        override fun getDescription() = "activate the dialog control"
        override fun perform(uiController: UiController, view: View) {
            assertTrue(view.performClick())
            uiController.loopMainThreadUntilIdle()
        }
    }

    private fun openCreation(activity: MainActivity) {
        val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
        ui.navLibrary.performClick()
        val model = ViewModelProvider(activity)[LibraryViewModel::class.java]
        if (ui.categoryPlaylists.isSelected && ui.flow.selected?.creation != true) ui.categoryAlbums.performClick()
        if (!ui.categoryPlaylists.isSelected) model.savedPlaylistKey = "create:playlist"
        ui.categoryPlaylists.performClick()
        assertFalse(ui.openAlbum.isClickable)
        assertFalse(ui.openAlbum.performClick())
        assertTrue(ui.flow.selected?.creation == true)
        assertTrue(ui.flow.performClick())
    }

    @Test fun persistenceOrderingMissingSongsAndArtworkReplacement() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TaktoDatabase::class.java).build()
        val repo = PlaylistRepository(context, db.playlistDao())
        val draft = PlaylistDraft(name = "First tape")
        val first = "content://media/external/audio/media/2"
        val missing = "content://media/external/audio/media/7"
        val second = "content://media/external/audio/media/1"
        val bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        try {
            draft.songs.addAll(listOf(first, missing, first, second))
            draft.artworkKind = "custom"
            draft.pendingArt = PlaylistArtwork.compose(context.cacheDir, bitmap, draft.framing)
            repo.save(draft)
            val stored = repo.playlists.first().single()
            assertEquals(listOf(first, missing, second), stored.songs.sortedBy { it.position }.map { it.songUri })
            val firstFile = checkNotNull(repo.artworkFile(stored.playlist.artworkRef))
            assertTrue(firstFile.isFile)
            val track = Track(Uri.parse(first), TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "One"), null))
            val next = track.copy(uri = Uri.parse(second))
            assertEquals(listOf(track, next), orderedPlaylistTracks(stored, mapOf(first to track, second to next)))
            val editing = PlaylistCassette(stored, firstFile).draft()
            editing.name = "Edited"
            editing.songs.remove(first)
            editing.songs.add(first)
            val nonexistent = java.io.File(context.cacheDir, "missing-${draft.id}.webp")
            editing.pendingArt = nonexistent
            assertTrue(runCatching { repo.save(editing) }.isFailure)
            assertTrue(firstFile.exists())
            assertEquals("First tape", repo.playlists.first().single().playlist.name)
            editing.pendingArt = PlaylistArtwork.compose(context.cacheDir, bitmap, editing.framing)
            repo.save(editing)
            val updated = repo.playlists.first().single()
            assertEquals(stored.playlist.id, updated.playlist.id)
            assertEquals("Edited", updated.playlist.name)
            assertEquals(listOf(missing, second, first), updated.songs.sortedBy { it.position }.map { it.songUri })
            assertFalse(firstFile.exists())
            val latest = checkNotNull(repo.artworkFile(updated.playlist.artworkRef))
            assertTrue(latest.exists())
            repo.delete(draft.id)
            assertTrue(repo.playlists.first().isEmpty())
            assertFalse(latest.exists())
        } finally {
            repo.delete(draft.id)
            bitmap.recycle()
            db.close()
        }
    }

    @Test fun fitFillAndRotationShareAnUndistortedSquareCrop() {
        val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val framing = ArtworkFraming()
        val matrix = Matrix()
        fun bounds(): RectF {
            framing.matrix(bitmap, matrix)
            return RectF(0f, 0f, 400f, 200f).also { matrix.mapRect(it) }
        }
        try {
            framing.fill = false
            assertEquals(RectF(0f, .25f, 1f, .75f), bounds())
            framing.fill = true
            assertEquals(RectF(-.5f, 0f, 1.5f, 1f), bounds())
            framing.turns = 1
            val rotated = bounds()
            assertEquals(1f, rotated.width(), .0001f)
            assertEquals(2f, rotated.height(), .0001f)
            framing.x = 100f
            assertTrue(bounds().left < 1f)
            framing.reset()
            assertEquals(RectF(-.5f, 0f, 1.5f, 1f), bounds())
        } finally { bitmap.recycle() }
    }
}
