package com.takto.app.ui.home

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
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
    @Test fun pausedTrackSeekControlsCollapseWithoutResizingTheCardAndRevealOnTap() {
        val state = PlaybackState(
            mediaId = "content://media/external/audio/media/1",
            title = "Seek visibility fixture",
            artist = "Test artist",
            durationMs = 120_000,
            positionMs = 12_000,
            canSeek = true,
        )
        val scope = CoroutineScope(Dispatchers.Main)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home: HomePage
            lateinit var seek: SeekBar
            lateinit var card: FrameLayout
            lateinit var title: TextView
            var attachedHome: HomePage? = null
            var openedPlayer = false
            try {
                scenario.onActivity { activity ->
                    home = HomePage(activity, LocalArtwork(activity), scope, PlaybackConnection(activity),
                        showPlayer = { openedPlayer = true }, openLibrary = {}, openCollection = {},
                        playAdded = { _, _ -> }, onAddedActions = { _, _ -> }, openAdded = {}, saved = null,
                    )
                    activity.addContentView(home, ViewGroup.LayoutParams(-1, -1))
                    attachedHome = home
                    home.show(true)
                    home.renderPlayback(state)
                    seek = home.descendants().filterIsInstance<SeekBar>().single()
                    card = generateSequence(seek.parent as? View) { it.parent as? View }
                        .filterIsInstance<FrameLayout>().first { it.isClickable }
                    title = card.descendants().filterIsInstance<TextView>().single { it.text == state.title }
                }
                await(scenario, "The seek controls should be visible when entering Home") {
                    seek.isShown && seek.height > 0 && card.height > 0
                }
                lateinit var cardBounds: Rect
                var expandedTitleTop = 0
                scenario.onActivity {
                    cardBounds = boundsIn(home, card)
                    expandedTitleTop = boundsIn(card, title).top
                }

                val start = SystemClock.elapsedRealtime()
                await(scenario, "Position updates should allow the seek controls to hide") {
                    home.renderPlayback(state.copy(positionMs = state.positionMs + SystemClock.elapsedRealtime() - start))
                    home.renderProgress()
                    !seek.isShown && boundsIn(card, title).top > expandedTitleTop
                }
                scenario.onActivity {
                    assertEquals(cardBounds, boundsIn(home, card))
                    assertTrue(card.performClick())
                    assertTrue("Artwork tap should reveal the controls on Home", !openedPlayer)
                }
                await(scenario, "Artwork tap should restore the expanded layout") {
                    seek.isShown && boundsIn(card, title).top == expandedTitleTop
                }
                scenario.onActivity { assertEquals(cardBounds, boundsIn(home, card)) }
                SystemClock.sleep(900)
                scenario.onActivity { assertTrue(card.performClick()) }
                SystemClock.sleep(1_350)
                scenario.onActivity { assertTrue("A repeated artwork tap should restart the timer", seek.isShown) }
                await(scenario, "The controls should hide again after the artwork tap") { !seek.isShown }
                scenario.onActivity {
                    home.renderPlayback(state.copy(mediaId = "content://media/external/audio/media/2"))
                }
                await(scenario, "Changing the track should restore the expanded layout") {
                    seek.isShown && boundsIn(card, title).top == expandedTitleTop
                }

                val downTime = SystemClock.uptimeMillis()
                scenario.onActivity {
                    val before = seek.progress
                    dispatchSeekTouch(seek, downTime, MotionEvent.ACTION_DOWN, 0.25f)
                    dispatchSeekTouch(seek, downTime, MotionEvent.ACTION_MOVE, 0.70f)
                    assertTrue("Moving the finger should start scrubbing", seek.progress > before)
                }
                SystemClock.sleep(2_400)
                scenario.onActivity {
                    assertTrue("The seek controls should stay visible during a scrub", seek.isShown)
                    dispatchSeekTouch(seek, downTime, MotionEvent.ACTION_UP, 0.70f)
                }
                SystemClock.sleep(1_000)
                scenario.onActivity { assertTrue("Ending the scrub should restart the timer", seek.isShown) }
                await(scenario, "The controls should auto-hide after scrubbing stops") { !seek.isShown }
                scenario.onActivity {
                    home.show(false)
                    home.show(true)
                    assertTrue("Returning to Home should reveal the controls", seek.isShown)
                }
            } finally {
                scenario.onActivity { attachedHome?.let { (it.parent as? ViewGroup)?.removeView(it) } }
                scope.cancel()
            }
        }
    }

    private fun dispatchSeekTouch(seek: SeekBar, downTime: Long, action: Int, fraction: Float) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
            seek.width * fraction, seek.height / 2f, 0)
        try {
            assertTrue("The seek bar should handle action $action", seek.dispatchTouchEvent(event))
        } finally {
            event.recycle()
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
