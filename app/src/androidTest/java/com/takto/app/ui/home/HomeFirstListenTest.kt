package com.takto.app.ui.home

import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeFirstListenTest {
    @Test fun welcomeOpensLibraryAndYieldsToPlayback() {
        val scope = CoroutineScope(Dispatchers.Main)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    var libraryOpens = 0
                    val home = HomePage(
                        activity, LocalArtwork(activity), scope, PlaybackConnection(activity),
                        showPlayer = {}, openLibrary = { libraryOpens++ }, openCollection = {},
                        playAdded = { _, _ -> }, onAddedActions = { _, _ -> }, openAdded = {}, saved = null,
                    )
                    activity.addContentView(home, ViewGroup.LayoutParams(-1, -1))
                    home.show(true)
                    home.renderPlayback(PlaybackState(), firstListen = true)

                    fun hasVisibleText(text: CharSequence) = home.descendants().filterIsInstance<TextView>()
                        .any { it.isShown && it.text.toString() == text.toString() }

                    val welcome = activity.getText(R.string.home_first_listen)
                    assertTrue(hasVisibleText(welcome))
                    assertTrue(hasVisibleText(activity.getText(R.string.home_first_listen_subtitle)))
                    assertFalse(home.descendants().filterIsInstance<SeekBar>().any { it.isShown })
                    val openLibrary = home.descendants().first {
                        it.isShown && it.contentDescription == activity.getText(R.string.home_open_library)
                    }
                    assertTrue(openLibrary.performClick())
                    assertEquals(1, libraryOpens)

                    val playing = PlaybackState(
                        mediaId = "content://media/external/audio/media/1",
                        title = "First playback fixture",
                        isPlaying = true,
                        isConnected = true,
                    )
                    home.renderPlayback(playing, firstListen = true)
                    assertFalse(hasVisibleText(welcome))
                    assertTrue(hasVisibleText("First playback fixture"))
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
