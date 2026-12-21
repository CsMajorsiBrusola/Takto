package com.takto.app.ui.home

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.MainActivity
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeSeekVisibilityTest {
    @Test fun seekControlsFollowActualPlaybackWithoutResizingTheCard() {
        val state = PlaybackState(
            mediaId = "content://media/external/audio/media/1",
            title = "Seek visibility fixture",
            artist = "Test artist",
            durationMs = 120_000,
            positionMs = 12_000,
            canSeek = true,
            isConnected = true,
        )
        val scope = CoroutineScope(Dispatchers.Main)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home: HomePage
            lateinit var seek: SeekBar
            lateinit var card: FrameLayout
            lateinit var title: TextView
            var attachedHome: HomePage? = null
            try {
                scenario.onActivity { activity ->
                    home = HomePage(activity, LocalArtwork(activity), scope, PlaybackConnection(activity),
                        showPlayer = {}, openLibrary = {}, openCollection = {},
                        playAdded = { _, _ -> }, onAddedActions = { _, _ -> }, openAdded = {}, saved = null,
                    )
                    activity.addContentView(home, ViewGroup.LayoutParams(-1, -1))
                    attachedHome = home
                    home.show(true)
                    home.renderPlayback(state)
                    seek = home.descendants().filterIsInstance<SeekBar>().single()
                    card = generateSequence(seek.parent as? View) { it.parent as? View }
                        .filterIsInstance<FrameLayout>().first { it.childCount >= 4 }
                    title = card.descendants().filterIsInstance<TextView>().single { it.text == state.title }
                }
                await(scenario, "A restored paused track starts with the seek controls hidden") {
                    !seek.isShown && card.height > 0
                }
                lateinit var cardBounds: Rect
                var collapsedTitleTop = 0
                scenario.onActivity {
                    cardBounds = boundsIn(home, card)
                    collapsedTitleTop = boundsIn(card, title).top
                    assertTrue("A paused card does not reveal seek controls on tap", !card.performClick())
                    home.renderPlayback(state.copy(isPlaying = true))
                    assertTrue(seek.isEnabled)
                }
                await(scenario, "Active playback should expand the seek controls") {
                    seek.isShown && boundsIn(card, title).top < collapsedTitleTop
                }
                scenario.onActivity { assertEquals(cardBounds, boundsIn(home, card)) }
                SystemClock.sleep(1_000)
                scenario.onActivity { assertTrue("Seek controls should still be visible after one second", seek.isShown) }
                await(scenario, "The seek controls should collapse after the playback window") {
                    !seek.isShown && boundsIn(card, title).top == collapsedTitleTop
                }
                val next = state.copy(mediaId = "content://media/external/audio/media/2")
                scenario.onActivity {
                    home.renderPlayback(next.copy(isPlaying = true))
                    assertTrue("Changing the playing track should reveal the controls", seek.isEnabled)
                    home.renderPlayback(next)
                    assertTrue("Pausing should disable scrubbing immediately", !seek.isEnabled)
                }
                await(scenario, "Pausing should collapse the seek controls promptly") {
                    !seek.isShown && boundsIn(card, title).top == collapsedTitleTop
                }
                scenario.onActivity {
                    home.renderPlayback(next.copy(isPlaying = true))
                    assertTrue("Resuming should reveal seek controls", seek.isEnabled)
                    home.show(false)
                }
                SystemClock.sleep(2_150)
                scenario.onActivity {
                    home.show(true)
                    home.renderPlayback(next.copy(isPlaying = true))
                    assertTrue("Returning to Home should not restart an expired seek window", !seek.isShown)
                }
            } finally {
                scenario.onActivity { attachedHome?.let { (it.parent as? ViewGroup)?.removeView(it) } }
                scope.cancel()
            }
        }
    }

    private fun await(scenario: ActivityScenario<MainActivity>, message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 4_000
        do {
            var ready = false
            scenario.onActivity { ready = condition() }
            if (ready) return
            SystemClock.sleep(60)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError(message)
    }

    private fun boundsIn(parent: ViewGroup, view: View) = Rect(0, 0, view.width, view.height).also {
        parent.offsetDescendantRectToMyCoords(view, it)
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
