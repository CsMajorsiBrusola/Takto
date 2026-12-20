package com.takto.app.library

import android.content.Context
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.takto.app.library.db.ListeningHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HomeCollectionSelectorTest {
    @Test fun resolvesAndOrdersRecentCollectionsAndKeepsDailyRediscovery() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("home-test-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val day = System.currentTimeMillis() / 86_400_000L
        val now = System.currentTimeMillis()
        fun track(id: Int, title: String, added: Long?) = Track(
            "content://media/external/audio/media/$id".toUri(),
            TrackMetadataResolver.resolve(IndexedTrackMetadata(), EmbeddedTags(album = title, artist = "Artist")),
            "external", id.toLong(), dateAddedSeconds = added,
        )
        val recent = track(1, "Recent", null)
        val current = track(2, "Current", null)
        val new = track(3, "New", now / 1000 - 60)
        val old = track(4, "Old", now / 1000 - 90 * 86_400)
        val index = AlbumIndex(listOf(recent, current, new, old))
        val albums = index.visible(listOf(recent, current, new, old))
        val state = LibraryState(albums = albums, tracks = albums.flatMap { it.tracks },
            hasPermission = true, fullAlbumIndex = index)
        val playlist = Album("system:liked", "Liked", null, false, listOf(recent), liked = true)
        fun history(track: Track, key: String, time: Long) = ListeningHistoryEntry(key, track.uri.toString(), time)
        val history = listOf(
            history(recent, "system:liked", now),
            history(recent, "track:${recent.uri}", now - 1),
            history(recent, "album:${albums.first().key}", now - 2),
        )
        try {
            val first = HomeCollectionSelector(preferences)
                .select(state, listOf(playlist), history, current.uri.toString(), day)
            assertEquals(listOf("Liked", "Recent"), first.recent.map { it.title })
            assertEquals(listOf(new, old), first.added)
            assertTrue(first.rediscover?.title in listOf("New", "Old"))

            val repeated = HomeCollectionSelector(preferences)
                .select(state.copy(albums = albums.reversed()), listOf(playlist), history, current.uri.toString(), day)
            assertEquals(first.rediscover?.key, repeated.rediscover?.key)
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test fun addedSongsUsePositiveMediaStoreDatesAndBreakTiesByUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("home-test-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        fun track(id: Int, added: Long?) = Track(
            "content://media/external/audio/media/$id".toUri(),
            TrackMetadataResolver.resolve(IndexedTrackMetadata(album = "Shared album"), null),
            "external", 1, dateAddedSeconds = added,
        )
        val earlier = track(1, 1)
        val first = track(2, 30)
        val second = track(3, 30)
        val unknown = listOf(track(4, null), track(5, 0), track(6, -1))
        val tracks = listOf(earlier, second, first) + unknown
        val state = LibraryState(tracks = tracks, hasPermission = true, fullAlbumIndex = AlbumIndex(tracks))
        try {
            val added = HomeCollectionSelector(preferences)
                .select(state, emptyList(), emptyList(), null, 1).added
            assertEquals(listOf(first, second, earlier), added)
        } finally {
            preferences.edit().clear().commit()
        }
    }
}
