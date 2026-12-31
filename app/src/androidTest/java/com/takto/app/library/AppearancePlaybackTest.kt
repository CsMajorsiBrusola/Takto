package com.takto.app.library

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.playback.PlayerViewModel
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearancePlaybackTest {
    @Test fun changingAppearanceAndRotatingPreservesPlaybackAndQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = LibraryAppearancePreferences(context)
        val original = preferences.load()
        val fixtures = PrivateAudioFixtures(context, "continuity")
        try {
            val tracks = List(2) { index ->
                val uri = fixtures.silentWave("continuity-$index", sampleRate = 16_000, seconds = 30)
                val metadata = TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Continuity ${index + 1}"), null)
                Track(uri, metadata, durationMs = 30_000)
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var player: PlayerViewModel
                var orientation = Configuration.ORIENTATION_UNDEFINED
                scenario.onActivity { activity ->
                    orientation = activity.resources.configuration.orientation
                    player = ViewModelProvider(activity)[PlayerViewModel::class.java]
                    player.playback.connect()
                }
                try {
                    val playback = player.playback
                    await { playback.state.value.isConnected }
                    scenario.onActivity { playback.play(tracks, 0) }
                    val first = tracks[0].uri.toString()
                    await { playback.state.value.let { it.isPlaying && it.mediaId == first && it.canSeek } }
                    val landscape = orientation != Configuration.ORIENTATION_LANDSCAPE
                    scenario.onActivity { activity ->
                        activity.findViewById<View>(R.id.nav_settings).performClick()
                        activity.findViewById<View>(R.id.settings_open_appearance).performClick()
                        activity.findViewById<View>(R.id.background_gradient).performClick()
                        playback.seek(first, 5000)
                    }
                    await { playback.state.value.positionMs >= 4500 }
                    scenario.onActivity { activity ->
                        activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    val target = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                    await {
                        var rotated = false
                        scenario.onActivity { activity ->
                            rotated = activity.resources.configuration.orientation == target
                            if (rotated) assertSame(player, ViewModelProvider(activity)[PlayerViewModel::class.java])
                        }
                        rotated
                    }
                    await { playback.state.value.let { it.isPlaying && it.mediaId == first && it.positionMs >= 4500 } }
                    scenario.onActivity { playback.togglePlayback() }
                    await { !playback.state.value.willPlay }
                    scenario.onActivity { playback.togglePlayback() }
                    await { playback.state.value.isPlaying }
                    scenario.onActivity { playback.next() }
                    await { playback.state.value.mediaId == tracks[1].uri.toString() }
                } finally {
                    scenario.onActivity {
                        if (player.playback.state.value.willPlay) player.playback.togglePlayback()
                    }
                }
            }
        } finally {
            try {
                preferences.save(original)
            } finally {
                fixtures.close()
            }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8000
        while (!condition()) {
            assertTrue("Timed out waiting for playback or orientation", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }
}
