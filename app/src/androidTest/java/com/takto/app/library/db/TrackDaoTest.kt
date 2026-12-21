package com.takto.app.library.db

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.library.EmbeddedTags
import com.takto.app.library.IndexedTrackMetadata
import com.takto.app.library.TrackMetadataResolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackDaoTest {
    private lateinit var database: TaktoDatabase
    private lateinit var dao: TrackDao

    @Before
    fun openDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, TaktoDatabase::class.java).build()
        dao = database.trackDao()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun insertsReadsUpdatesAndDeletesNullableMetadata() = runBlocking {
        val entry = track(1)
        val id = dao.insert(entry)
        assertEquals(entry.copy(id = id), dao.getTrack(id))
        assertEquals(1, dao.count())

        val updated = entry.copy(id = id, title = "New title", bitDepth = 24, sampleRateHz = 96_000)
        assertEquals(1, dao.update(updated))
        assertEquals(updated, dao.getTrack(id))

        assertEquals(1, dao.delete(id))
        assertNull(dao.getTrack(id))
        assertEquals(0, dao.count())
    }

    @Test
    fun upsertKeepsIdsAndDoesNotRemoveTracksOutsideTheBatch() = runBlocking {
        val first = track(1, title = "First")
        val second = track(2, title = "Second")
        dao.upsertBatch(listOf(first, second))
        val originals = dao.getAll().associateBy { it.mediaStoreId }

        dao.upsertBatch(listOf(first.copy(title = "Updated"), first.copy(title = "Latest"), track(3)))
        dao.upsertBatch(emptyList())
        val saved = dao.getAll().associateBy { it.mediaStoreId }

        assertEquals(3, dao.count())
        assertEquals(originals.getValue(1).id, saved.getValue(1).id)
        assertEquals("Latest", saved.getValue(1).title)
        assertEquals(originals.getValue(2), saved.getValue(2))
        assertNotNull(saved[3])
    }

    @Test
    fun sourceAndAlbumIdentitiesAreScopedToMediaStoreVolume() = runBlocking {
        val primary = track(17, volume = "external_primary").copy(albumId = 9, trackNumber = 2)
        val removable = track(17, volume = "ABCD-1234").copy(albumId = 9, trackNumber = 1)
        dao.upsertBatch(listOf(primary, removable, primary))

        val primaryTrack = dao.observeAlbum(primary.volume, 9).first().single()
        val removableTrack = dao.observeAlbum(removable.volume, 9).first().single()
        assertNotEquals(primaryTrack.id, removableTrack.id)
        assertEquals(primary.copy(id = primaryTrack.id), primaryTrack)
        assertEquals(removable.copy(id = removableTrack.id), removableTrack)

        val duplicate = runCatching { dao.insert(primary) }.exceptionOrNull()
        assertTrue(duplicate is SQLiteConstraintException)
        assertEquals(2, dao.count())
    }

    @Test
    fun batchPersistsRawTagsResolvedDisplayAndArtistIdentityOrder() = runBlocking {
        val indexed = IndexedTrackMetadata("Indexed title", "Indexed Artist", "Album", 2001, "recording.flac")
        val embedded = EmbeddedTags(
            title = "   Main Artist - Song (Live)   ",
            artist = " Main Artist; Earth, Wind & Fire; mei ehara ; ",
            trackNumber = "1/7",
        )
        val resolved = TrackMetadataResolver.resolve(indexed, embedded)
        val entry = track(1).copy(
            indexed = indexed,
            embedded = embedded,
            title = resolved.title,
            artistCredit = resolved.artistCredit,
            album = resolved.album,
            trackNumber = resolved.trackNumber,
        )
        dao.upsertBatch(listOf(entry, track(2)))

        val stored = dao.getAll().single { it.mediaStoreId == 1L }.toTrack()
        assertEquals("Song (Live)", stored.metadata.title)
        assertEquals("Main Artist, Earth, Wind & Fire, mei ehara", stored.metadata.artist)
        assertEquals(listOf("Main Artist", "Earth, Wind & Fire", "mei ehara"), stored.metadata.artistCredit?.identities)
        assertEquals(embedded.artist, stored.metadata.artistCredit?.raw)
        assertEquals(resolved, stored.metadata)
    }

    @Test
    fun refreshCorrectsCachedMetadataWithoutChangingTheTrackIdentity() = runBlocking {
        val rawTitle = "19. Taylor Swift - The Other Side Of The Door (Taylorâ€™s)"
        val indexed = IndexedTrackMetadata(
            title = rawTitle,
            artist = "Taylor Swift",
            trackNumber = 19,
            displayName = "19. Taylor Swift - The Other Side Of The Door (Taylor’s).flac",
        )
        val embedded = EmbeddedTags(title = rawTitle, artist = "Taylor Swift", trackNumber = "19")
        val initial = track(19, title = rawTitle).copy(indexed = indexed, embedded = embedded)
        val id = dao.insert(initial)
        val resolved = TrackMetadataResolver.resolve(indexed, embedded)

        dao.upsertBatch(listOf(initial.copy(title = resolved.title, artistCredit = resolved.artistCredit)))

        val updated = dao.observeAll().first().single()
        assertEquals(id, updated.id)
        assertEquals(initial.contentUri, updated.contentUri)
        assertEquals("The Other Side Of The Door (Taylor’s)", updated.title)
        assertEquals("Taylor Swift", updated.artistCredit?.display)
        assertEquals(rawTitle, updated.embedded?.title)
        assertEquals(rawTitle, updated.indexed.title)
    }

    @Test
    fun observesTheCompleteBatchAfterItsTransactionCommits() = runBlocking {
        withTimeout(5_000) {
            val observedInitial = CompletableDeferred<Unit>()
            val next = async {
                dao.observeAll().onEach { observedInitial.complete(Unit) }.drop(1).first()
            }
            observedInitial.await()
            dao.upsertBatch(listOf(track(1), track(2)))
            assertEquals(listOf(1L, 2L), next.await().map { it.mediaStoreId })
        }
    }

    @Test
    fun recentlyAddedLimitsResultsWithoutRemovingOtherLibraryTracks() = runBlocking {
        val tracks = (1L..55L).map { id -> track(id).copy(dateAddedSeconds = 1 + id / 2) }
        val unknown = listOf(track(101), track(102).copy(dateAddedSeconds = 0))
        dao.upsertBatch(tracks.take(3) + unknown)
        var preview = dao.observeRecentlyAddedPreview().first()
        assertEquals(3, preview.size)
        assertFalse(preview.any { it.hasMore })

        dao.upsertBatch(tracks.subList(3, 5))
        preview = dao.observeRecentlyAddedPreview().first()
        assertEquals(5, preview.size)
        assertFalse(preview.any { it.hasMore })

        dao.upsertBatch(tracks.drop(5))
        val ordered = tracks.sortedWith(compareByDescending<TrackEntity> { it.dateAddedSeconds }
            .thenBy { it.contentUri }).map { it.contentUri }
        preview = dao.observeRecentlyAddedPreview().first()
        assertEquals(ordered.take(5), preview.map { it.track.contentUri })
        assertTrue(preview.all { it.hasMore })
        assertEquals(ordered.take(50), dao.observeRecentlyAddedTracklist().first().map { it.contentUri })
        assertEquals(tracks.size + unknown.size, dao.count())
    }
    private fun track(mediaId: Long, volume: String = "external_primary", title: String? = null) =
        TrackEntity(
            volume = volume,
            mediaStoreId = mediaId,
            contentUri = "content://media/$volume/audio/media/$mediaId",
            indexed = IndexedTrackMetadata(),
            title = title,
        )
}
