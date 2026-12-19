package com.takto.app.library

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ListView
import androidx.core.view.WindowCompat
import android.view.View
import android.view.ViewGroup
import com.takto.app.library.db.PlaylistEntity
import com.takto.app.library.db.StoredPlaylist
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.lifecycleScope
import com.takto.app.MainActivity
import com.takto.app.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.playback.LocalArtwork
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtworkLoadTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sharedMissAndLargerArtworkReuse(): Unit = runBlocking {
        val file = File.createTempFile("shared", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val loader = LocalArtwork(context)
            val tasks = List(16) { async { loader.lookupFile(file, 127) } }
            val hits = tasks.awaitAll()
            assertTrue(hits.all { it === hits.first() })
            assertEquals(1, loader.extractionCount)
            assertEquals(128, hits.first().bitmap?.width)
            assertEquals(1024, loader.lookupFile(file, 1024).bitmap?.width)
            assertEquals(2, loader.extractionCount)
            assertEquals(256, loader.lookupFile(file, 256).bitmap?.width)
            assertEquals(2, loader.extractionCount)
            assertTrue(loader.cachedBytes in 1..loader.cacheLimit)
            Log.i("TaktoThumb", "16 callers, 1 thumbnail extraction, budget=${loader.cacheLimit}")
        } finally {
            file.delete()
        }
    }

    @Test fun failedFileCanBeRetried(): Unit = runBlocking {
        val file = File.createTempFile("invalid", ".png", context.cacheDir)
        try {
            val loader = LocalArtwork(context)
            assertSame(LocalArtwork.Result.Failed, loader.lookupFile(file, 128))
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertNotNull(loader.lookupFile(file, 128).bitmap)
        } finally {
            file.delete()
        }
    }

    @Test fun recyclingCancelsOldWorkAndKeepsTheCorrectImage() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val old = CompletableDeferred<LocalArtwork.Result>()
            val cancelled = CompletableDeferred<Unit>()
            val newImage = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            lateinit var image: ArtworkImage
            scenario.onActivity { activity ->
                image = ArtworkImage(activity)
                activity.addContentView(image, FrameLayout.LayoutParams(126, 126))
                image.bind(activity.lifecycleScope, R.drawable.ic_player_cassette) {
                    try { old.await() } finally { cancelled.complete(Unit) }
                }
            }
            SystemClock.sleep(350)
            scenario.onActivity { activity ->
                assertTrue(image.isShown)
                if (ArtworkPulse.durationScale(image) > 0f) assertTrue(ArtworkPulse.watching(image))
                assertNull(image.drawable)
                assertEquals(126, image.width)
                image.bind(activity.lifecycleScope, R.drawable.ic_player_cassette) {
                    LocalArtwork.Result.Loaded(newImage)
                }
                assertSame(newImage, (image.drawable as BitmapDrawable).bitmap)
                assertEquals(255, image.imageAlpha)
                assertFalse(ArtworkPulse.watching(image))
                old.complete(LocalArtwork.Result.Missing)
            }
            scenario.onActivity { activity ->
                assertTrue(cancelled.isCompleted)
                assertSame(newImage, (image.drawable as BitmapDrawable).bitmap)
                assertEquals(126, image.width)
                for (result in listOf(LocalArtwork.Result.Missing, LocalArtwork.Result.Failed)) {
                    image.bind(activity.lifecycleScope, R.drawable.ic_player_cassette) { result }
                    assertNotNull(image.drawable)
                }
                image.bind(activity.lifecycleScope, R.drawable.ic_player_cassette) {
                    delay(5000)
                    LocalArtwork.Result.Missing
                }
            }
            SystemClock.sleep(300)
            scenario.onActivity {
                image.visibility = View.GONE
                assertFalse(ArtworkPulse.watching(image))
                assertNull(image.drawable)
            }
        }
    }

    @Test fun pendingSearchIsDelayedAndDoesNotBlockMetadataOrPlaybackActions() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var page: GlobalSearchPage
            var played: Track? = null
            val song = Track(android.net.Uri.parse("content://media/external/audio/media/9999999999"),
                TrackMetadataResolver.resolve(IndexedTrackMetadata(title = "Local song"), null))
            scenario.onActivity { activity ->
                page = GlobalSearchPage(activity, LocalArtwork(context), activity.lifecycleScope,
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView),
                    null, {}, {}, { tracks, index -> played = tracks[index] }, { _, _ -> })
                activity.addContentView(page, FrameLayout.LayoutParams(-1, -1))
                page.activate(true)
                page.setArtworkActive(true)
                val field = page.findViewById<EditText>(R.id.global_query)
                field.setText("old")
                field.setText("local")
                assertFalse(page.showingPendingRows)
            }
            SystemClock.sleep(550)
            scenario.onActivity {
                assertTrue(page.showingPendingRows)
                page.display(SearchGroups(emptyList(), emptyList(), emptyList(), listOf(song)))
                assertFalse(page.showingPendingRows)
                val rows = listOf(R.id.global_songs, R.id.global_collections)
                    .map { page.findViewById<ListView>(it) }.single { it.visibility == View.VISIBLE }
                val row = rows.adapter.getView(1, null, rows)
                val labels = arrayListOf<View>()
                row.findViewsWithText(labels, "Local song", View.FIND_VIEWS_WITH_TEXT)
                assertTrue(labels.isNotEmpty())
                assertTrue(row.performClick())
                assertSame(song, played)
                page.findViewById<EditText>(R.id.global_query).setText("nothing")
                page.display(SearchGroups(emptyList(), emptyList(), emptyList(), emptyList()))
            }
            SystemClock.sleep(400)
            scenario.onActivity {
                assertFalse(page.showingPendingRows)
                val labels = arrayListOf<View>()
                page.findViewsWithText(labels, context.getString(R.string.library_search_no_results), View.FIND_VIEWS_WITH_TEXT)
                assertTrue(labels.isNotEmpty())
            }
        }
    }

    @Test fun visiblePlaylistImagesMatchAfterScrollingAndChangingQueries() {
        val files = listOf(Color.RED, Color.GREEN, Color.BLUE).map { color ->
            File.createTempFile("row", ".png", context.cacheDir).also { file ->
                val image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                image.eraseColor(color)
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
            }
        }
        val items = List(40) { index ->
            val file = files[index % files.size]
            val record = PlaylistEntity("p$index", "Playlist $index", "custom", file.name, 0, 0)
            Album(record.id, record.name, null, false, emptyList(), PlaylistCassette(StoredPlaylist(record, emptyList()), file))
        }
        val loader = LocalArtwork(context)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var page: GlobalSearchPage
                lateinit var rows: ListView
                scenario.onActivity { activity ->
                    page = GlobalSearchPage(activity, loader, activity.lifecycleScope,
                        WindowCompat.getInsetsController(activity.window, activity.window.decorView),
                        null, {}, {}, { _, _ -> }, { _, _ -> })
                    activity.addContentView(page, FrameLayout.LayoutParams(-1, -1))
                    page.activate(true)
                    page.setArtworkActive(true)
                    page.findViewById<EditText>(R.id.global_query).setText("Playlist")
                    page.display(SearchGroups(emptyList(), emptyList(), items, emptyList()))
                    rows = page.findViewById(R.id.global_collections)
                }
                for (first in listOf(1, 15, 28, 3)) {
                    scenario.onActivity { rows.setSelection(first) }
                    SystemClock.sleep(400)
                    scenario.onActivity {
                        assertTrue(rows.childCount > 0)
                        for (i in 0 until rows.childCount) {
                            val index = rows.firstVisiblePosition + i - 1
                            if (index < 0) continue
                            val row = rows.getChildAt(i) as ViewGroup
                            val art = row.getChildAt(0) as ArtworkImage
                            val expected = listOf(Color.RED, Color.GREEN, Color.BLUE)[index % 3]
                            assertEquals(expected, (art.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
                        }
                    }
                }
                scenario.onActivity {
                    val query = page.findViewById<EditText>(R.id.global_query)
                    query.setText("new")
                    query.setText("latest")
                    page.display(SearchGroups(emptyList(), emptyList(), listOf(items[2]), emptyList()))
                }
                SystemClock.sleep(250)
                scenario.onActivity {
                    val row = rows.getChildAt(1) as ViewGroup
                    val art = row.getChildAt(0) as ArtworkImage
                    assertEquals(Color.BLUE, (art.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
                    assertEquals(3, loader.extractionCount)
                }
            }
        } finally {
            files.forEach { it.delete() }
        }
    }

    @Test fun thumbnailBatch(): Unit = runBlocking {
        val files = List(12) { File.createTempFile("thumb", ".jpg", context.cacheDir) }
        try {
            val source = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888)
            files.forEachIndexed { i, file ->
                source.eraseColor(0xff333333.toInt() + i)
                file.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            source.recycle()
            val loader = LocalArtwork(context)
            val start = SystemClock.elapsedRealtimeNanos()
            val cold = files.map { async { loader.lookupFile(it, 127) } }.awaitAll()
            val middle = SystemClock.elapsedRealtimeNanos()
            repeat(10) {
                files.forEachIndexed { i, file -> assertSame(cold[i], loader.lookupFile(file, 127)) }
            }
            val end = SystemClock.elapsedRealtimeNanos()
            val bytes = cold.sumOf { checkNotNull(it.bitmap).allocationByteCount }
            Log.i("TaktoThumb", "cold12us=${(middle-start)/1000} warm120us=${(end-middle)/1000} bytes=$bytes")
        } finally {
            files.forEach { it.delete() }
        }
    }
}
