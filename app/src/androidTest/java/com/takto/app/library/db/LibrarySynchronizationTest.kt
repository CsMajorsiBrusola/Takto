package com.takto.app.library.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.library.EmbeddedTags
import com.takto.app.library.IndexedTrackMetadata
import com.takto.app.library.LibraryDiscovery
import com.takto.app.library.LibraryRepository
import com.takto.app.library.LibraryScanProgress
import com.takto.app.library.LibraryScanStage
import com.takto.app.library.LibrarySource
import com.takto.app.library.TrackMetadataResolver
import com.takto.app.library.VolumeSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySynchronizationTest {
    private lateinit var database: TaktoDatabase
    private lateinit var dao: TrackDao
    private lateinit var repository: LibraryRepository
    private lateinit var source: TestSource

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, TaktoDatabase::class.java).build()
        dao = database.trackDao()
        source = TestSource()
        repository = LibraryRepository(dao, source)
    }

    @After
    fun close() = database.close()

    @Test
    fun reportsOnlyResolvedUniqueTracksAndUsesCacheWithoutScanEvents() = runBlocking {
        source.entries = listOf(track(1), track(1), track(2))
        val progress = mutableListOf<LibraryScanProgress>()
        repository.refresh(force = false) { progress.add(it) }

        assertEquals(2, dao.count())
        assertEquals(2, source.extractions)
        assertEquals(LibraryScanStage.METADATA, progress.first().stage)
        assertEquals(0, progress.first().foundTracks)
        assertEquals(LibraryScanStage.PERSISTENCE, progress.last().stage)
        assertEquals(2, progress.last().foundTracks)
        assertTrue(progress.zipWithNext().all { (before, after) ->
            before.foundTracks <= after.foundTracks &&
                (before.fraction ?: 0f) <= (after.fraction ?: 0f)
        })
        assertTrue(progress.all { (it.fraction ?: 0f) in 0f..<1f })

        progress.clear()
        source.discoveryError = IllegalStateException("A cache hit must skip discovery")
        repository.refresh(force = false) { progress.add(it) }
        assertTrue(progress.isEmpty())
        assertEquals(2, dao.count())
    }

    @Test
    fun emptyDiscoveryReportsZeroAndNoCompletedFraction() = runBlocking {
        val progress = mutableListOf<LibraryScanProgress>()
        repository.refresh(force = false) { progress.add(it) }
        assertEquals(0, dao.count())
        assertTrue(progress.isNotEmpty())
        assertTrue(progress.all { it.foundTracks == 0 && (it.fraction ?: 0f) in 0f..<1f })
    }

    @Test
    fun sameCountMetadataRefreshRejectsStaleIndexSnapshot() = runBlocking {
        val original = track(1)
        source.entries = listOf(original)
        repository.refresh(force = false)
        val before = repository.tracks.first()

        source.entries = listOf(original.copy(
            scanSignature = "updated",
            indexed = original.indexed.copy(title = "Updated song"),
        ))
        val result = repository.refresh(force = true)
        val after = repository.tracks.first()

        assertEquals(before.size, after.size)
        assertEquals("Updated song", after.single().metadata.title)
        assertTrue(!result.matches(before))
        assertTrue(result.matches(after))
    }

    @Test
    fun cancellationAfterWritingFirstBatchRollsBackEntireSynchronization() = runBlocking {
        source.entries = listOf(track(1))
        repository.refresh(force = false)
        val saved = dao.getAll()
        source.entries = (2L..102L).map { track(it) }

        val failure = runCatching {
            repository.refresh(force = true) { progress ->
                if (progress.stage == LibraryScanStage.PERSISTENCE && (progress.fraction ?: 0f) > .91f) {
                    throw CancellationException("Canceled after a Room write batch")
                }
            }
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertEquals(saved, dao.getAll())
    }

    @Test
    fun addsModifiesAndSkipsUnchangedTracksUsingSourceIdentity() = runBlocking {
        val original = track(1)
        val untouched = track(2)
        source.entries = listOf(original, original, untouched)
        repository.refresh(force = false)
        val initial = dao.getAll().associateBy { it.mediaStoreId }
        assertEquals(2, source.extractions)

        repository.refresh(force = true)
        assertEquals(2, source.extractions)
        assertEquals(initial, dao.getAll().associateBy { it.mediaStoreId })

        source.entries = listOf(original.copy(scanSignature = "new-generation"), untouched, track(3))
        repository.refresh(force = true)
        val updated = dao.getAll().associateBy { it.mediaStoreId }
        assertEquals(4, source.extractions)
        assertEquals(3, updated.size)
        assertEquals(initial.getValue(1).id, updated.getValue(1).id)
        assertEquals("new-generation", updated.getValue(1).scanSignature)
        assertEquals(initial.getValue(2), updated.getValue(2))
        repository.fullRescan()
        assertEquals(7, source.extractions)
    }

    @Test
    fun onlyDeletesConfirmedRowsAndKeepsUnmountedAndUnconfirmedRows() = runBlocking {
        source.mounted = setOf("primary", "card")
        val primary = track(1)
        val card = track(1, volume = "card")
        val unconfirmed = track(2)
        source.entries = listOf(primary, card, unconfirmed)
        repository.refresh(force = true)
        val saved = dao.getAll()
        source.entries = emptyList()
        source.mounted = setOf("primary")
        source.confirm = { _, missing -> missing.filter { it.mediaStoreId == 1L }.map { it.id }.toSet() }
        repository.refresh(force = true)
        assertEquals(saved.filter { it.volume == "card" || it.mediaStoreId == 2L }, dao.getAll())
        assertEquals(3, source.extractions)
    }

    @Test
    fun permissionDenialAndFailedDiscoveryOrConfirmationLeaveCacheIntact() = runBlocking {
        val initial = track(1)
        source.entries = listOf(initial)
        repository.refresh(force = true)
        val saved = dao.getAll()
        source.entries = listOf(track(2))

        source.discoveryError = SecurityException("denied")
        assertTrue(runCatching { repository.refresh(true) }.exceptionOrNull() is SecurityException)
        source.discoveryError = IllegalStateException("query failed")
        assertTrue(runCatching { repository.refresh(true) }.exceptionOrNull() is IllegalStateException)
        source.discoveryError = null
        source.confirm = { _, _ -> throw IllegalStateException("incomplete volume") }
        assertTrue(runCatching { repository.refresh(true) }.exceptionOrNull() is IllegalStateException)
        assertEquals(saved, dao.getAll())
    }

    @Test
    fun cancellationBeforeCommitPreservesCachedRows() = runBlocking {
        source.entries = listOf(track(1))
        repository.refresh(force = true)
        val saved = dao.getAll()
        val validating = CompletableDeferred<Unit>()
        source.entries = listOf(track(2))
        source.confirm = { _, _ ->
            validating.complete(Unit)
            awaitCancellation()
        }
        val refresh = launch { repository.refresh(true) }
        try {
            withTimeout(5_000) { validating.await() }
        } finally {
            refresh.cancelAndJoin()
        }
        assertEquals(saved, dao.getAll())
    }

    @Test
    fun outdatedCorruptedMetadataIsReprocessedFromRawTagsWithoutExtraction() = runBlocking {
        val raw = "19. Taylor Swift - The Other Side Of The Door (Taylorâ€™s)"
        val candidate = track(19).copy(
            indexed = IndexedTrackMetadata(raw, "Taylor Swift", trackNumber = 19, displayName = "$raw.flac")
        )
        val tags = EmbeddedTags(raw, "Taylor Swift", trackNumber = "19")
        // One migrated v1 row and one row whose fingerprint survives a future resolver upgrade.
        val v1 = candidate.copy(scanSignature = null, embedded = tags, title = raw)
        val versioned = candidate.copy(mediaStoreId = 20, contentUri = track(20).contentUri)
        val firstId = dao.insert(v1)
        val secondId = dao.insert(versioned.copy(embedded = tags, title = raw, resolverVersion = -1))
        source.entries = listOf(candidate, versioned)

        repository.refresh(force = false)

        assertEquals(0, source.extractions)
        for (id in listOf(firstId, secondId)) {
            val corrected = checkNotNull(dao.getTrack(id))
            assertEquals("The Other Side Of The Door (Taylor’s)", corrected.title)
            assertEquals(raw, corrected.embedded?.title)
            assertEquals(TrackMetadataResolver.VERSION, corrected.resolverVersion)
        }
    }

    @Test
    fun transientlyUnreadableTrackDoesNotReplaceExistingMetadata() = runBlocking {
        source.entries = listOf(track(1))
        repository.refresh(force = true)
        val saved = dao.getAll()
        source.entries = listOf(track(1).copy(scanSignature = "changed"))
        source.unreadable = true
        repository.refresh(force = true)
        assertEquals(saved, dao.getAll())
    }

    @Test
    fun transactionRollsBackAnInsertWhenTheUpdateViolatesSourceUniqueness() = runBlocking {
        val first = track(1)
        val secondId = dao.insert(track(2))
        dao.insert(first)
        val saved = dao.getAll()
        val error = runCatching {
            dao.applySynchronization(listOf(track(3)), listOf(first.copy(id = secondId)), listOf(secondId))
        }.exceptionOrNull()
        assertTrue(error != null && error !is CancellationException)
        assertEquals(saved, dao.getAll())
        assertNull(dao.getAll().find { it.mediaStoreId == 3L })
    }

    private fun track(id: Long, volume: String = "primary") = TrackEntity(
        volume = volume,
        mediaStoreId = id,
        contentUri = "content://media/$volume/audio/media/$id",
        indexed = IndexedTrackMetadata(title = "Track $id"),
        fileSizeBytes = 1000,
        dateModifiedSeconds = 100,
        scanSignature = "signature-$id",
    )

    private class TestSource : LibrarySource {
        var entries = emptyList<TrackEntity>()
        var mounted = setOf("primary")
        var discoveryError: RuntimeException? = null
        var unreadable = false
        var extractions = 0
        var confirm: suspend (LibraryDiscovery, List<TrackEntity>) -> Set<Long> = { _, _ -> emptySet() }

        override suspend fun discover(): LibraryDiscovery {
            discoveryError?.let { throw it }
            return LibraryDiscovery(entries, mounted, mounted.associateWith { VolumeSnapshot("version", 1) })
        }

        override suspend fun resolve(discovered: TrackEntity, cached: TrackEntity?, extract: Boolean): TrackEntity? {
            if (extract) extractions++
            if (unreadable) return null
            val raw = if (extract) EmbeddedTags(title = discovered.indexed.title) else cached?.embedded
            val metadata = TrackMetadataResolver.resolve(discovered.indexed, raw)
            return discovered.copy(
                embedded = raw,
                title = metadata.title,
                artistCredit = metadata.artistCredit,
                resolverVersion = TrackMetadataResolver.VERSION,
            )
        }

        override suspend fun confirmRemovals(discovery: LibraryDiscovery, missing: List<TrackEntity>): Set<Long> =
            confirm(discovery, missing)
    }
}
