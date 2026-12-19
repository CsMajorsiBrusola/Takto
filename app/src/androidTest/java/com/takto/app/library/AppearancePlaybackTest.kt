package com.takto.app.library

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.R
import com.takto.app.databinding.ScreenLibraryBinding
import com.takto.app.playback.PlayerViewModel
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AppearancePlaybackTest {
    @Test fun changingAppearanceAndRotatingPreservesPlaybackAndQueue() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val preferences = LibraryAppearancePreferences(context)
        val original = preferences.load()
        val fixtures = mutableListOf<Uri>()
        try {
            val tracks = List(2) { index ->
                val uri = checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, "takto-continuity-${SystemClock.elapsedRealtime()}-$index.wav")
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                    // The owning app can play the fixture while it stays out of regular library queries.
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }))
                fixtures += uri
                checkNotNull(resolver.openOutputStream(uri)).use(::writeSilentWave)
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
                        val ui = ScreenLibraryBinding.bind(activity.findViewById(R.id.library_screen))
                        ui.navSettings.performClick()
                        ui.appearanceSettings.backgroundGlow.performClick()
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
            preferences.save(original)
            fixtures.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8000
        while (!condition()) {
            assertTrue("Timed out waiting for playback or orientation", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }

    private fun writeSilentWave(output: OutputStream) {
        val sampleRate = 16_000
        val dataBytes = sampleRate * 2 * 30
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(dataBytes + 36)
            .put("WAVEfmt ".encodeToByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
            .put("data".encodeToByteArray()).putInt(dataBytes)
        output.write(header.array())
        output.write(ByteArray(dataBytes))
    }
}
