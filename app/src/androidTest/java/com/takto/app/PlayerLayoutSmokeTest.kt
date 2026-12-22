package com.takto.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.SeekBar
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.databinding.ScreenPlayerBinding
import com.takto.app.playback.LocalArtwork
import com.takto.app.playback.PlaybackConnection
import com.takto.app.playback.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class PlayerLayoutSmokeTest {
    @Test
    fun portraitBindingInflatesAndMeasuresTheApprovedControls() = onMain {
        val binding = ScreenPlayerBinding.inflate(inflater(Configuration.ORIENTATION_PORTRAIT))
        measureAndLayout(binding.root, 480, 880)

        assertEquals(R.id.close_player, binding.closePlayer.id)
        assertEquals(R.id.artwork_frame, binding.artworkFrame.id)
        assertTrue(binding.artworkFrame.width > 0)
        assertEquals(binding.artworkFrame.width, binding.artworkFrame.height)
        assertEquals(5, binding.taktoPortraitTransport.childCount)
        assertEquals(View.VISIBLE, binding.seekBar.visibility)
        assertTrue(binding.seekBar.width > 0 && binding.seekBar.height > 0)
    }

    @Test
    fun portraitSeekThumbStaysConnectedToProgress() = onMain {
        val binding = ScreenPlayerBinding.inflate(inflater(Configuration.ORIENTATION_PORTRAIT, 320, 520))
        val seek = binding.seekBar
        seek.isEnabled = true
        seek.refreshDrawableState()
        measureAndLayout(seek, 272, 48)
        val ivory = seek.context.getColor(R.color.takto_portrait_primary)
        val bitmap = Bitmap.createBitmap(seek.width, seek.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        try {
            for (pressed in listOf(false, true)) {
                seek.isPressed = pressed
                for (percent in listOf(0, 1, 5, 50, 95, 99, 100)) {
                    seek.progress = seek.max * percent / 100
                    bitmap.eraseColor(0)
                    seek.draw(canvas)
                    val center = seek.paddingLeft + seek.thumb.bounds.centerX() - seek.thumbOffset
                    val expected = seek.paddingLeft +
                        ((seek.width - seek.paddingLeft - seek.paddingRight) * percent / 100f).roundToInt()
                    assertEquals("Thumb center at $percent%", expected, center)
                    val y = (seek.height - seek.paddingBottom) / 2
                    for (x in seek.paddingLeft + 2..center) {
                        // Allow antialiasing where the round thumb meets the rounded fill.
                        val red = android.graphics.Color.red(bitmap.getPixel(x, y))
                        assertTrue("Gap at x=$x, progress=$percent%, pressed=$pressed",
                            red >= android.graphics.Color.red(ivory) - 4)
                    }
                    assertEquals("Thumb at $percent%, pressed=$pressed, bounds=${seek.thumb.bounds}", ivory, bitmap.getPixel(center, y))
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun portraitCompactViewport() = checkPortraitViewport("compact", 320, 520)

    @Test
    fun portraitStandardViewport() = checkPortraitViewport("standard", 393, 740)

    @Test
    fun portraitTallViewport() = checkPortraitViewport("tall", 430, 900)

    private fun checkPortraitViewport(name: String, width: Int, height: Int) = onMain {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val captureInflater = inflater(Configuration.ORIENTATION_PORTRAIT, width, height)
        val binding = ScreenPlayerBinding.inflate(captureInflater)
        val presenter = PortraitPlayer(binding, PlaybackConnection(app), LocalArtwork(app)) {}
        try {
            presenter.setActive(true)
            presenter.setVisible(true)
            val albumTitle = when (name) {
                "compact" -> null
                "standard" -> "Evening Sessions"
                else -> "An Exceptionally Long Album Title That Must Remain Available to Accessibility Services"
            }
            val track = PlaybackState(
                mediaId = "preview",
                title = "夜明けのセッション · Portrait Preview",
                artist = "Takto Preview",
                audioMimeType = if (name == "compact") "audio/mpeg" else "audio/flac",
                sampleRate = if (name == "tall") 96000 else 44100,
                durationMs = 245000,
                isConnected = true,
                canSeek = true,
                canShuffle = true,
                canRepeat = true,
                canSkipPrevious = true,
                canSkipNext = true,
            )
            for (missing in listOf(null, "  ", "<unknown>", "Unknown", "Unknown Album")) {
                presenter.render(track.copy(albumTitle = missing))
                assertEquals("Songs", binding.taktoPortraitAlbum.text.toString())
            }
            presenter.render(track.copy(albumTitle = "Original Album"))
            assertEquals("Original Album", binding.taktoPortraitAlbum.text.toString())
            presenter.render(track.copy(albumTitle = albumTitle))
            measureAndLayout(binding.root, width, height)
            // The detached root has its measured bounds after the first layout pass.
            presenter.setVisible(true)
            repeat(2) {
                binding.playerContent.forceLayout()
                binding.artworkFrame.forceLayout()
                measureAndLayout(binding.root, width, height)
            }

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                binding.root.draw(Canvas(bitmap))
                app.openFileOutput("portrait-header-$name.png", Context.MODE_PRIVATE).use { output ->
                    assertTrue("PNG capture failed for $name", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
            } finally {
                bitmap.recycle()
            }

            fun bounds(view: View) = Rect(0, 0, view.width, view.height).apply {
                binding.root.offsetDescendantRectToMyCoords(view, this)
            }

            val artwork = bounds(binding.artworkFrame)
            val seek = bounds(binding.seekBar)
            val transport = bounds(binding.taktoPortraitTransport)
            val footer = bounds(binding.lyrics.parent as View)
            val footerGap = footer.top - transport.bottom
            val timestampGap = transport.top - bounds(binding.elapsedTime).bottom
            assertTrue("$name transport should be vertically centered", abs(timestampGap - footerGap) <= 1)
            val heading = bounds(binding.taktoPortraitHeading)
            val album = bounds(binding.taktoPortraitAlbum)
            assertTrue(abs(heading.centerX() - width / 2) <= 1)
            assertTrue(abs(album.centerX() - width / 2) <= 1)
            assertEquals(2, album.top - heading.bottom)
            assertEquals(albumTitle ?: "Songs", binding.taktoPortraitAlbum.createAccessibilityNodeInfo().text.toString())
            val albumLayout = binding.taktoPortraitAlbum.layout
            assertEquals(1, albumLayout.lineCount)
            app.openFileOutput("portrait-$name.txt", Context.MODE_PRIVATE).bufferedWriter().use { output ->
                output.write("viewport=${width}x$height artwork=$artwork seek=$seek transport=$transport footer=$footer gap=$footerGap\n")
            }
            assertEquals("$name artwork ratio", artwork.width(), artwork.height())
            assertTrue("$name artwork width was ${artwork.width()}", artwork.width() in 104..(width - 38))
            assertTrue("$name artwork must remain centered", abs(artwork.centerX() - width / 2) <= 1)
            assertEquals("$name seek left margin", 24, seek.left)
            assertEquals("$name seek right margin", width - 24, seek.right)
            assertEquals("$name transport count", 5, binding.taktoPortraitTransport.childCount)
            assertTrue("$name metadata and seek must follow artwork", artwork.bottom < seek.top)
            assertTrue("$name transport must follow the seek track", seek.centerY() < transport.top)
            assertTrue("$name footer must follow transport", footer.top >= transport.bottom)
            assertEquals("$name footer clearance", 18, height - footer.bottom)
            assertEquals("$name audio summary should stay on one line", 1, binding.audioInfo.layout.lineCount)
            assertTrue(abs(bounds(binding.audioInfo).centerX() - width / 2) <= 1)
        } finally {
            presenter.dispose()
        }
    }

    @Test
    fun landscapePlayerPlacesArtworkBesideControls() = onMain {
        val binding = ScreenPlayerBinding.inflate(inflater(Configuration.ORIENTATION_LANDSCAPE, 800, 400))
        val context = binding.root.context
        val presenter = PortraitPlayer(binding, PlaybackConnection(context), LocalArtwork(context)) {}
        try {
            presenter.setVisible(true)
            measureAndLayout(binding.root, 800, 400)
            presenter.setVisible(true)
            measureAndLayout(binding.root, 800, 400)
            assertTrue(binding.artworkFrame.right <= binding.taktoPortraitTrack.left)
            assertTrue(binding.taktoPortraitFooter.bottom <= binding.playerContent.height)
        } finally {
            presenter.dispose()
        }
    }

    @Test
    fun immersivePreferencePersistsAndTogglesControlsOnTheSamePresenter() = onMain {
        val binding = ScreenPlayerBinding.inflate(inflater(Configuration.ORIENTATION_PORTRAIT, 393, 740))
        val context = binding.root.context
        val preference = PlayerStyle(context)
        val original = preference.immersive
        val presenter = PortraitPlayer(binding, PlaybackConnection(context), LocalArtwork(context)) {}
        try {
            preference.immersive = true
            assertTrue(PlayerStyle(context).immersive)
            presenter.setVisible(true)
            assertEquals(View.GONE, binding.shuffle.visibility)
            assertEquals(View.VISIBLE, binding.volumeRow.visibility)
            assertTrue(binding.root.background is NowPlayingBackdrop)
            assertEquals(View.VISIBLE, binding.spaceBeforeQueue.visibility)
            assertTrue(binding.playPause.background is android.graphics.drawable.RippleDrawable)
            presenter.render(PlaybackState(mediaId = "fixture", audioMimeType = "audio/flac", positionMs = 5000))
            assertEquals(context.getString(R.string.now_lossless), binding.audioInfo.text.toString())
            presenter.render(PlaybackState(mediaId = "fixture", audioMimeType = "audio/mpeg", positionMs = 5000))
            assertTrue(binding.audioInfo.text.isEmpty())
            preference.immersive = false
            presenter.setVisible(true)
            assertEquals(View.VISIBLE, binding.shuffle.visibility)
            assertEquals(View.GONE, binding.volumeRow.visibility)
        } finally {
            presenter.dispose()
            preference.immersive = original
        }
    }

    @Test
    fun immersiveLandscapeKeepsControlsToTheRightAndHeaderLowOnTheLeft() = onMain {
        val binding = ScreenPlayerBinding.inflate(inflater(Configuration.ORIENTATION_LANDSCAPE, 780, 340))
        val context = binding.root.context
        val preference = PlayerStyle(context)
        val original = preference.immersive
        val presenter = PortraitPlayer(binding, PlaybackConnection(context), LocalArtwork(context)) {}
        try {
            preference.immersive = true
            presenter.setVisible(true)
            measureAndLayout(binding.root, 780, 340)
            presenter.setVisible(true)
            measureAndLayout(binding.root, 780, 340)
            assertTrue(binding.taktoPortraitTrack.left > binding.playerContent.width * .45f)
            assertTrue(binding.taktoPortraitHeader.right < binding.taktoPortraitTrack.left)
            assertTrue(binding.taktoPortraitHeader.top > binding.closePlayer.bottom)
            assertTrue(binding.playerOptions.bottom <= binding.taktoPortraitTrack.top)
            assertTrue(binding.volumeRow.bottom <= binding.taktoPortraitFooter.top)
        } finally {
            presenter.dispose()
            preference.immersive = original
        }
    }
    private fun onMain(check: () -> Unit) {
        var result: Result<Unit>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(check) }
        checkNotNull(result).getOrThrow()
    }

    private fun inflater(orientation: Int, widthDp: Int? = null, heightDp: Int? = null): LayoutInflater {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(app.resources.configuration).apply {
            this.orientation = orientation
            if (widthDp != null && heightDp != null) {
                densityDpi = DisplayMetrics.DENSITY_MEDIUM
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                smallestScreenWidthDp = minOf(widthDp, heightDp)
                fontScale = 1f
            }
        }
        val local = app.createConfigurationContext(config)
        return LayoutInflater.from(ContextThemeWrapper(local, R.style.Theme_Takto))
    }

    private fun measureAndLayout(view: View, width: Int, height: Int) {
        view.forceLayout()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
    }
}
