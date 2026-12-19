package com.takto.app.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.MainActivity
import com.takto.app.library.db.PlaylistEntity
import com.takto.app.library.db.StoredPlaylist
import com.takto.app.playback.LocalArtwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class FocusedArtworkTest {
    @Test fun rapidDragPublishesBeforeReleaseAndCustomReplacementUsesNewIdentity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun cover(color: Int): File = File.createTempFile("cover-", ".png", context.cacheDir).also { file ->
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
        }
        val files = listOf(cover(Color.RED), cover(Color.GREEN), cover(Color.BLUE))
        fun cassette(id: String, file: File) = Album(id, id, "Mixtape", false, emptyList(),
            PlaylistCassette(StoredPlaylist(PlaylistEntity(id, id, "custom", file.name, 0, 0), emptyList()), file))
        val first = cassette("first", files[0])
        val next = cassette("next", files[1])
        val replacement = cassette("first", files[2])
        val blank = Album("missing", "Missing", null, false, emptyList(), creation = true)
        val loader = LocalArtwork(context)
        val events = LinkedBlockingQueue<Pair<String?, Int?>>()
        val nextArtworkLoaded = CountDownLatch(1)
        fun await(color: Int, file: File) {
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (true) {
                val event = checkNotNull(events.poll((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0),
                    TimeUnit.MILLISECONDS)) { "Artwork did not arrive for ${file.name}" }
                if (event.first == null) continue
                assertEquals("playlist:${file.name}", event.first)
                assertEquals(color, event.second)
                return
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var flow: CassetteFlow
                scenario.onActivity { activity ->
                    flow = CassetteFlow(activity, null)
                    activity.addContentView(flow, ViewGroup.LayoutParams(480, 500))
                    flow.onFocusedArtwork = { key, bitmap -> events.add(key to bitmap?.getPixel(0, 0)) }
                    flow.onNearbyArtwork = { nearby ->
                        if (nearby.any { it.key == "playlist:${files[1].name}" }) nextArtworkLoaded.countDown()
                    }
                    flow.setActive(true)
                    flow.submit(listOf(first, next, blank), first.key, loader)
                }
                await(Color.RED, files[0])
                assertTrue("Neighbor artwork did not load", nextArtworkLoaded.await(5, TimeUnit.SECONDS))
                scenario.onActivity {
                    fun touch(action: Int, x: Float) {
                        val now = SystemClock.uptimeMillis()
                        val event = MotionEvent.obtain(now, now, action, x, flow.height / 2f, 0)
                        flow.onTouchEvent(event)
                        event.recycle()
                    }
                    touch(MotionEvent.ACTION_DOWN, 430f)
                    repeat(5) {
                        touch(MotionEvent.ACTION_MOVE, 210f)
                        assertEquals(next.key, flow.selected?.key)
                        assertEquals("playlist:${files[1].name}" to Color.GREEN, events.poll())
                        touch(MotionEvent.ACTION_MOVE, 430f)
                        assertEquals(first.key, flow.selected?.key)
                        assertEquals("playlist:${files[0].name}" to Color.RED, events.poll())
                    }
                    flow.submit(listOf(replacement, next, blank), replacement.key, loader)
                }
                await(Color.BLUE, files[2])
                scenario.onActivity { flow.submit(listOf(blank), blank.key, loader) }
                assertEquals(null to null, events.poll(5, TimeUnit.SECONDS))
            }
        } finally {
            files.forEach(File::delete)
        }
    }
}
