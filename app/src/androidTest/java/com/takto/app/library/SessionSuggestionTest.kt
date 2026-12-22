package com.takto.app.library

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.library.db.TaktoDatabase
import com.takto.app.library.db.TrackEntity
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionSuggestionTest {
    @Test
    fun retainsReadableSuggestionAndReplacesItWhenFileDisappears() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val database = Room.inMemoryDatabaseBuilder(context, TaktoDatabase::class.java).build()
        try {
            PrivateAudioFixtures(context, "session-suggestion").use { audio ->
                val dao = database.trackDao()
                val repository = LibraryRepository(dao, LocalAudioLibrary(context))
                val playable = (1..2).map { audio.silentWave("song-$it", 8_000, 1) }
                val otherUris = (1..64).map {
                    Uri.fromFile(File(context.cacheDir, "missing-session-suggestion-$it.wav"))
                }
                dao.upsertBatch((playable + otherUris).mapIndexed { index, uri ->
                    TrackEntity(
                        volume = "test",
                        mediaStoreId = index.toLong(),
                        contentUri = uri.toString(),
                        indexed = IndexedTrackMetadata(title = "Track $index"),
                    )
                })
                val catalog = dao.getAll().map(TrackEntity::toTrack)
                val picked = checkNotNull(repository.sessionSuggestion(resolver, catalog))
                assertTrue(picked.uri in playable)
                assertEquals(picked, repository.sessionSuggestion(resolver, catalog))
                assertEquals(picked, repository.sessionSuggestion(resolver, catalog.reversed()))

                assertTrue(File(checkNotNull(picked.uri.path)).delete())
                assertFalse(repository.isSuggestionPlayable(resolver, picked))
                val replacement = checkNotNull(repository.sessionSuggestion(resolver, catalog, unavailable = picked))
                assertEquals(playable.single { it != picked.uri }, replacement.uri)
                assertEquals(replacement, repository.sessionSuggestion(resolver, catalog))
            }
        } finally {
            database.close()
        }
    }
}
